//! Audio-only, clear AAC VOD offered by the player for a playable video.
//! Only the provider's own HTTPS playlists and complete ADTS frames are accepted.
use super::{client::YouTubeClient, json::Json, models::StreamInfo};
use reqwest::{Client, Url};
use std::sync::Arc;
use std::time::{Duration, SystemTime, UNIX_EPOCH};

const MAX_BODY: usize = 1024 * 1024;

#[derive(Clone, Debug)]
pub struct AudioPlaylist {
    http: Client,
    urls: Arc<[Url]>,
    last: Arc<[u8]>,
}

fn allowed(url: &Url) -> bool {
    url.scheme() == "https"
        && url
            .domain()
            .is_some_and(|h| h.ends_with(".googlevideo.com"))
        && url.username().is_empty()
        && url.password().is_none()
        && url.port().is_none()
}

fn media_url(s: &str) -> Option<Url> {
    Url::parse(s).ok().filter(allowed)
}

async fn read(http: &Client, url: &Url) -> Option<Vec<u8>> {
    let mut response = http.get(url.clone()).send().await.ok()?;
    if response.status() != 200
        || response
            .content_length()
            .is_some_and(|n| n > MAX_BODY as u64)
    {
        return None;
    }
    let mut bytes = Vec::new();
    while let Some(chunk) = response.chunk().await.ok()? {
        if bytes.len() + chunk.len() > MAX_BODY {
            return None;
        }
        bytes.extend_from_slice(&chunk);
    }
    Some(bytes)
}

async fn manifest(http: &Client, url: &Url) -> Option<String> {
    let body = String::from_utf8(read(http, url).await?).ok()?;
    if body.lines().next()? != "#EXTM3U"
        || body.contains("#EXT-X-KEY")
        || body.contains("#EXT-X-SESSION-KEY")
        || body.contains("#EXT-X-MAP")
        || body.contains("#EXT-X-BYTERANGE")
        || body.contains("#EXT-X-DISCONTINUITY")
    {
        return None;
    }
    Some(body)
}

fn audio_url(master: &str) -> Option<Url> {
    // Group 234 is AAC-LC. The low bitrate rendition uses HE-AAC.
    master
        .lines()
        .filter_map(|s| s.strip_prefix("#EXT-X-MEDIA:"))
        .find_map(|line| {
            let items = line.split(',');
            if !items.clone().any(|s| s == "TYPE=AUDIO")
                || !items.clone().any(|s| s == "GROUP-ID=\"234\"")
                || !items.clone().any(|s| s == "DEFAULT=YES")
            {
                return None;
            }
            media_url(line.split_once("URI=\"")?.1.split_once('"')?.0)
        })
}

fn segments(playlist: &str, expected: Option<f64>) -> Option<(Vec<Url>, f64)> {
    if playlist.trim_end().lines().last()? != "#EXT-X-ENDLIST" {
        return None;
    }
    let mut urls = Vec::new();
    let mut duration = 0.0;
    let mut pending = None;
    for line in playlist.lines().map(str::trim) {
        if let Some(time) = line.strip_prefix("#EXTINF:") {
            let seconds = time.split(',').next()?.parse::<f64>().ok()?;
            if !(seconds > 0.0 && seconds <= 30.0) || pending.is_some() {
                return None;
            }
            pending = Some(seconds);
        } else if !line.is_empty() && !line.starts_with('#') {
            duration += pending.take()?;
            urls.push(media_url(line)?);
        }
    }
    if pending.is_some() || urls.is_empty() || expected.is_some_and(|s| (s - duration).abs() > 3.0)
    {
        return None;
    }
    Some((urls, duration))
}

// Remove the packed-audio timestamp ID3 header on every segment. Validate frame
// boundaries before appending so a truncated HTTP answer can be retried cleanly.
fn frames(mut bytes: Vec<u8>) -> Option<Vec<u8>> {
    if bytes.starts_with(b"ID3") {
        let mut size = 0usize;
        for &b in bytes.get(6..10)? {
            if b >= 128 {
                return None;
            }
            size = (size << 7) + b as usize;
        }
        if 10 + size >= bytes.len() {
            return None;
        }
        bytes.drain(..10 + size);
    }
    if bytes.is_empty() {
        return None;
    }
    let mut rest = &bytes[..];
    while !rest.is_empty() {
        let h = rest.get(..7)?;
        if h[0] != 0xff || h[1] & 0xf6 != 0xf0 || h[2] >> 6 != 1 {
            return None;
        }
        let len = (((h[3] & 3) as usize) << 11) | ((h[4] as usize) << 3) | (h[5] >> 5) as usize;
        if len <= 7 {
            return None;
        }
        rest = rest.get(len..)?;
    }
    Some(bytes)
}

async fn fetch(http: &Client, url: &Url) -> Option<Vec<u8>> {
    frames(read(http, url).await?)
}

impl AudioPlaylist {
    pub fn len(&self) -> usize {
        self.urls.len()
    }
    pub fn is_empty(&self) -> bool {
        self.urls.is_empty()
    }

    pub async fn segment(&self, index: usize) -> Option<Vec<u8>> {
        let url = self.urls.get(index)?;
        if index + 1 == self.urls.len() {
            return Some(self.last.to_vec());
        }
        if let Some(data) = fetch(&self.http, url).await {
            return Some(data);
        }
        tokio::time::sleep(Duration::from_millis(200)).await;
        fetch(&self.http, url).await
    }
}

pub(super) async fn resolve(response: &Json, client: &YouTubeClient) -> Option<StreamInfo> {
    let data = response.get("streamingData");
    let root = media_url(&data.get("hlsManifestUrl").string()?)?;
    let http = Client::builder()
        .user_agent(client.user_agent)
        .timeout(Duration::from_secs(6))
        .redirect(reqwest::redirect::Policy::custom(|r| {
            if r.previous().len() < 3 && allowed(r.url()) {
                r.follow()
            } else {
                r.stop()
            }
        }))
        .build()
        .ok()?;
    let url = audio_url(&manifest(&http, &root).await?)?;
    let expected = response.get("videoDetails").get("lengthSeconds").double();
    let (urls, duration) = segments(&manifest(&http, &url).await?, expected)?;
    let (prefix, last) = if urls.len() == 1 {
        let only = fetch(&http, &urls[0]).await?;
        (only, Vec::new())
    } else {
        let (first, last) = tokio::join!(fetch(&http, urls.first()?), fetch(&http, urls.last()?));
        (first?, last?)
    };
    let now = SystemTime::now().duration_since(UNIX_EPOCH).ok()?.as_secs() as i64;
    let lifetime = data
        .get("expiresInSeconds")
        .int()
        .unwrap_or(21_540)
        .clamp(0, 21_600);
    Some(StreamInfo {
        url: url.into(),
        proxy_url: String::new(),
        headers: client.stream_headers(),
        codec: "AAC".into(),
        sample_rate: None,
        bitrate: None,
        loudness_db: response
            .get("playerConfig")
            .get("audioConfig")
            .get("loudnessDb")
            .double(),
        expires_at_unix: now + lifetime - 60,
        is_hls: true,
        approx_duration: Some(duration),
        format_label: "AAC · HLS".into(),
        content_length: None,
        mime_type: Some("audio/aac".into()),
        patched_init: None,
        prefix,
        hls: Some(AudioPlaylist {
            http,
            urls: urls.into(),
            last: last.into(),
        }),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_complete_vod_from_the_expected_provider() {
        let list = "#EXTM3U\n#EXTINF:7.0,\nhttps://s.googlevideo.com/one\n#EXT-X-ENDLIST\n";
        assert_eq!(segments(list, Some(7.0)).unwrap().0.len(), 1);
        assert!(segments(list, Some(180.0)).is_none());
        assert!(segments(&list.replace("#EXT-X-ENDLIST", ""), None).is_none());
        assert!(segments(
            &list.replace("s.googlevideo.com", "notgooglevideo.com"),
            None
        )
        .is_none());
        assert!(segments(&list.replace("https:", "http:"), None).is_none());
        assert!(segments(
            &list.replace("s.googlevideo.com", "s.googlevideo.com@127.0.0.1"),
            None
        )
        .is_none());
    }

    #[test]
    fn strips_timestamps_and_rejects_partial_adts() {
        let frame = vec![0xff, 0xf1, 0x50, 0x80, 1, 0x1f, 0xfc, 42];
        let mut data = b"ID3\x03\x00\x00\x00\x00\x00\x01a".to_vec();
        data.extend_from_slice(&frame);
        assert_eq!(frames(data.clone()).unwrap(), frame);
        data.pop();
        assert!(frames(data).is_none());
        assert!(frames(b"<html>denied</html>".to_vec()).is_none());
        assert!(frames(b"ID3".to_vec()).is_none());
    }
}
