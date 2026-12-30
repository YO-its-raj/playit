//! Guest streaming. Only catalog-issued IDs enter the player API. Links in the
//! user's own library stay on the separate, validated direct playback path.
use super::*;
use mochy_core::youtube::search::fold_phrase;

pub(super) fn video_id(id: &str) -> bool {
    id.len() == 11
        && id
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_'))
}

pub(super) fn youtube_song(song: &SongItem) -> bool {
    song.source.is_none() && video_id(&song.id)
}

fn trusted(url: &reqwest::Url, domains: &[&str]) -> bool {
    url.scheme() == "https"
        && url.username().is_empty()
        && url.password().is_none()
        && url.port().is_none()
        && url.domain().is_some_and(|host| {
            domains.iter().any(|&domain| {
                host == domain || host.strip_suffix(domain).is_some_and(|s| s.ends_with('.'))
            })
        })
}

pub(super) fn is_artwork_url(url: &str) -> bool {
    reqwest::Url::parse(url)
        .is_ok_and(|url| trusted(&url, &["ytimg.com", "googleusercontent.com", "ggpht.com"]))
}

fn recording_matches(song: &SongItem, title: &str, artist: &str, seconds: i64) -> bool {
    let artist = fold_phrase(artist);
    let title = fold_phrase(title);
    !artist.is_empty()
        && !title.is_empty()
        && fold_phrase(&song.title) == title
        && fold_phrase(&song.artist_names()) == artist
        && song
            .duration
            .filter(|&s| s > 0)
            .is_none_or(|s| seconds <= 0 || s.abs_diff(seconds) <= 3)
}

pub(super) async fn play(
    tube: &Arc<InnerTube>,
    local: &Arc<LocalMusic>,
    direct: &AuthorizedStreams,
    link: &Arc<LinkHub>,
    song: &SongItem,
    high_quality: bool,
) -> Result<Playable, String> {
    let reason = match start_stream(tube, &song.id, high_quality).await {
        Ok(playable) => return Ok(playable),
        Err(e) => e,
    };
    let fallback = async {
        // Try a matching local or connected copy first, preferring lossless files.
        let mut copies = combined_local_tracks(local, direct).await;
        copies.retain(|t| !t.offline && recording_matches(song, &t.title, &t.artist, t.duration));
        copies.sort_by_key(|t| {
            let format = t.format.to_ascii_lowercase();
            !["flac", "alac", "wav", "aiff"]
                .iter()
                .any(|ext| format.contains(ext))
        });
        for t in copies.into_iter().take(3) {
            if is_direct_id(&t.id) {
                if let Ok(Ok(audio)) =
                    tokio::time::timeout(Duration::from_secs(3), direct.play(&t.id)).await
                {
                    return Some(audio);
                }
            } else if let Some(Ok(audio)) = linked_or_local(link, local, &t.song()).await {
                return Some(audio);
            }
        }
        audius(song).await
    };
    match tokio::time::timeout(Duration::from_secs(11), fallback).await {
        Ok(Some(audio)) => Ok(audio),
        _ => Err(reason),
    }
}

// Avoid playing a cover, short preview, gated track or another artist's recording.
fn public_match<'a>(song: &SongItem, track: &'a Value) -> Option<&'a str> {
    if track["is_streamable"] != true
        || track["is_available"] != true
        || track["is_stream_gated"] != false
        || track["is_unlisted"] == true
        || track["is_delete"] == true
        || track["stream_conditions"].is_object()
        || (!song.explicit && track["is_explicit"] == true)
    {
        return None;
    }
    let id = track["id"].as_str()?;
    let artist = track["user"]["name"].as_str()?;
    let title = track["title"].as_str()?;
    let seconds = track["duration"].as_i64()?;
    let title = title
        .strip_prefix(artist)
        .and_then(|t| t.strip_prefix(" - "))
        .unwrap_or(title);
    (seconds > 0
        && (1..=32).contains(&id.len())
        && id.bytes().all(|b| b.is_ascii_alphanumeric())
        && recording_matches(song, title, artist, seconds))
    .then_some(id)
}

async fn audius(song: &SongItem) -> Option<Playable> {
    let artist = song.artist_names();
    if song.title.trim().is_empty() || artist.trim().is_empty() {
        return None;
    }
    let client = reqwest::Client::builder()
        .https_only(true)
        .connect_timeout(Duration::from_secs(4))
        .read_timeout(Duration::from_secs(12))
        .redirect(reqwest::redirect::Policy::custom(|attempt| {
            if attempt.previous().len() < 4
                && trusted(
                    attempt.url(),
                    &["audius.co", "audius.org", "r2.cloudflarestorage.com"],
                )
            {
                attempt.follow()
            } else {
                attempt.stop()
            }
        }))
        .build()
        .ok()?;
    let query = format!("{} {}", song.title, artist);
    let mut search = client
        .get("https://api.audius.co/v1/tracks/search")
        .query(&[
            ("query", query.as_str()),
            ("limit", "12"),
            ("app_name", "PlayitDesktop"),
        ])
        .send()
        .await
        .ok()?
        .error_for_status()
        .ok()?;
    let mut json = Vec::new();
    while let Some(chunk) = search.chunk().await.ok()? {
        if json.len() + chunk.len() > 1024 * 1024 {
            return None;
        }
        json.extend_from_slice(&chunk);
    }
    let body: Value = serde_json::from_slice(&json).ok()?;
    let id = body["data"]
        .as_array()?
        .iter()
        .find_map(|t| public_match(song, t))?;
    let url = format!("https://api.audius.co/v1/tracks/{id}/stream?app_name=PlayitDesktop");
    let response = client.get(url).send().await.ok()?;
    let size = response.content_length()?;
    let mime = response
        .headers()
        .get("content-type")?
        .to_str()
        .ok()?
        .split(';')
        .next()?;
    if response.status() != 200
        || !(1..=128 * 1024 * 1024).contains(&size)
        || !matches!(
            mime,
            "audio/mpeg" | "audio/mp3" | "audio/mp4" | "audio/flac" | "audio/ogg"
        )
    {
        return None;
    }
    let meta = StreamMeta {
        provider: "Audius".into(),
        media_id: id.to_owned(),
        mime: Some(mime.to_string()),
        file_size: Some(size),
        ..StreamMeta::default()
    };
    let buffer = StreamBuffer::new();
    let output = buffer.clone();
    tokio::spawn(async move {
        let mut at = 0;
        let mut total = None;
        let end = take_answer(
            response,
            &mut Transfer::Stream(&output),
            &mut at,
            &mut total,
        )
        .await;
        output.finish(matches!(end, Taken::Finished) && at == size);
    });
    Some(Playable {
        buffer,
        meta,
        duration: song.duration.map(|d| d as f64),
        loudness_db: None,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn song() -> SongItem {
        serde_json::from_value(json!({
            "id":"dQw4w9WgXcQ", "title":"My Song", "artists":[{"name":"Artist"}],
            "duration":190, "thumbnail":""
        }))
        .unwrap()
    }

    #[test]
    fn local_ids_and_untrusted_artwork_stay_off_the_network() {
        let mut track = song();
        assert!(youtube_song(&track));
        track.source = Some("local".into());
        assert!(!youtube_song(&track));
        assert!(!video_id("direct-0123456789abcdef"));
        assert!(is_artwork_url("https://i.ytimg.com/vi/id/cover.jpg"));
        assert!(!is_artwork_url("https://notytimg.com/"));
        assert!(!is_artwork_url("https://i.ytimg.com@127.0.0.1/"));
    }

    #[test]
    fn secondary_requires_a_matching_public_recording() {
        let base = json!({"title":"Artist - My Song", "user":{"name":"Artist"}, "id":"q5h8F",
            "duration":191, "is_available":true, "is_streamable":true, "is_stream_gated":false});
        assert_eq!(public_match(&song(), &base), Some("q5h8F"));
        for (key, value) in [
            ("title", json!("My Song (Remix)")),
            ("user", json!({"name":"Tribute"})),
            ("id", json!("../x")),
            ("duration", json!(30)),
            ("is_stream_gated", json!(true)),
            ("is_available", json!(false)),
            ("is_streamable", json!(false)),
            ("is_explicit", json!(true)),
        ] {
            let mut track = base.clone();
            track[key] = value;
            assert!(public_match(&song(), &track).is_none(), "{key}");
        }
    }

    #[tokio::test]
    #[ignore = "requires a live public Audius stream"]
    async fn live_secondary_audio() {
        let mut item = song();
        item.title = "Unlucky (Work in progress)".into();
        item.artists[0].name = "deadmau5".into();
        item.duration = Some(362);
        let audio = audius(&item).await.expect("a public, full-length match");
        assert_eq!(audio.meta.provider, "Audius");
        tokio::time::timeout(Duration::from_secs(20), async {
            while !audio.buffer.has_enough(32768) {
                assert!(!audio.buffer.failed());
                tokio::time::sleep(Duration::from_millis(20)).await;
            }
        })
        .await
        .unwrap();
        assert!(audio.meta.file_size.unwrap() > 1_000_000);
        audio.buffer.abandon();
    }

    #[tokio::test]
    #[ignore = "requires a live YouTube stream"]
    async fn live_refresh_after_forbidden_range() {
        use std::io::{Read, Write};
        let tube = InnerTube::new();
        let id = "dQw4w9WgXcQ";
        let (warm, click) = tokio::join!(tube.stream(id, true), tube.stream(id, true));
        let mut info = warm.expect("prefetch");
        assert_eq!(info.url, click.expect("click").url);
        assert_eq!(tube.stream_cache_len().await, 1);
        let offset = info.prefix.len();
        assert_eq!(offset, 96 * 1024);
        let size = info.content_length.unwrap();
        // Force a stale cached URL locally. The retry must use the actual provider,
        // resume after the prefix and return a complete file without user input.
        let listener = std::net::TcpListener::bind(("127.0.0.1", 0)).unwrap();
        info.url = format!("http://{}/stale", listener.local_addr().unwrap());
        let server = std::thread::spawn(move || {
            let (mut socket, _) = listener.accept().unwrap();
            let mut raw = Vec::new();
            let mut byte = [0];
            while !raw.ends_with(b"\r\n\r\n") {
                socket.read_exact(&mut byte).unwrap();
                raw.push(byte[0]);
            }
            let request = String::from_utf8(raw).unwrap().to_ascii_lowercase();
            assert!(request.contains(&format!("range: bytes={offset}-")));
            socket
                .write_all(
                    b"HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n",
                )
                .unwrap();
        });
        let buffer = StreamBuffer::new();
        let output = buffer.clone();
        transfer_audio(&tube, id, true, info, &mut Transfer::Stream(&output))
            .await
            .unwrap();
        server.join().unwrap();
        assert_eq!(buffer.len(), size);
        assert_eq!(tube.stream_cache_len().await, 1);
        tube.discard_failed_url(id, "https://expired.invalid").await;
        assert!(tube.cached_stream(id).await.is_some());
        tube.recover().await;
        assert!(tube.cached_stream(id).await.is_none());
    }
}
