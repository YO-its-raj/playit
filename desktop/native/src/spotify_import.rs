//! Offline, metadata-only Spotify playlist import. No service requests, IDs are
//! informational only, and tracks can only resolve to already indexed local media.
//! Supports Spotify account-data playlist JSON, Spotify API-shaped JSON exports,
//! flat JSON arrays, and Exportify-style CSV with a header row.

use serde_json::Value;
use std::collections::HashMap;
use std::fs::File;
use std::io::{self, Read};
use std::path::Path;
use unicode_normalization::UnicodeNormalization;

pub const MAX_EXPORT_BYTES: usize = 8 * 1024 * 1024;
pub const MAX_TRACKS: usize = 10_000;
const MAX_PLAYLISTS: usize = 100;
const MAX_COLUMNS: usize = 128;
const MAX_FIELD_BYTES: usize = 8192;
const MAX_METADATA_CHARS: usize = 500;
const MAX_TRACK_DURATION_MS: u64 = 24 * 60 * 60 * 1000;
const DURATION_TOLERANCE_MS: u64 = 2_000;
const DEFAULT_PLAYLIST_NAME: &str = "Imported Spotify playlist";

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ImportedTrack {
    pub title: String,
    pub artist: String,
    pub album: Option<String>,
    pub spotify_id: Option<String>,
    pub duration_ms: Option<u64>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ImportedPlaylist {
    pub name: String,
    pub tracks: Vec<ImportedTrack>,
    /// Rows without usable song title/artist, including episode entries.
    pub skipped: usize,
}

#[derive(Clone, Copy, Debug)]
pub struct LocalTrackMeta<'a> {
    pub id: &'a str,
    pub title: &'a str,
    pub artist: &'a str,
    pub album: &'a str,
    pub duration_ms: Option<u64>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum TrackMatch {
    Matched(String),
    Missing,
    Ambiguous,
}

#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct MatchReport {
    /// In exported playlist order, with repeated matching tracks retained.
    pub matched_ids: Vec<String>,
    /// One result per valid imported metadata row, in export order.
    pub rows: Vec<TrackMatch>,
    pub matched: usize,
    pub missing: usize,
    pub ambiguous: usize,
}

fn clean(value: &str) -> Option<String> {
    let value = value.trim();
    if value.is_empty() || value.chars().count() > MAX_METADATA_CHARS
        || value.chars().any(|c| c.is_control())
    {
        return None;
    }
    Some(value.to_owned())
}

fn name(value: Option<&str>) -> String {
    value.and_then(clean).filter(|s| s.chars().count() <= 128)
        .unwrap_or_else(|| DEFAULT_PLAYLIST_NAME.to_owned())
}

fn spotify_id(raw: &str) -> Option<String> {
    let raw = raw.trim();
    let id = raw.strip_prefix("spotify:track:")
        .or_else(|| raw.strip_prefix("https://open.spotify.com/track/"))
        .unwrap_or(raw).split(['?', '#']).next()?;
    if id.len() == 22 && id.bytes().all(|b| b.is_ascii_alphanumeric()) {
        Some(id.to_owned())
    } else {
        None
    }
}

fn milliseconds(value: &str) -> Option<u64> {
    value.trim().parse::<u64>().ok()
        .filter(|n| *n > 0 && *n <= MAX_TRACK_DURATION_MS)
}

fn make_track(title: &str, artist: &str, album: Option<&str>, id: Option<&str>,
    duration_ms: Option<u64>) -> Option<ImportedTrack>
{
    Some(ImportedTrack {
        title: clean(title)?,
        artist: clean(artist)?,
        album: album.and_then(clean),
        spotify_id: id.and_then(spotify_id),
        duration_ms: duration_ms.filter(|n| *n > 0 && *n <= MAX_TRACK_DURATION_MS),
    })
}

/// Read at most MAX_EXPORT_BYTES+1 bytes from a chooser-selected, regular file.
/// The first read is bounded even if the file grows after metadata inspection.
pub fn read_export(path: &Path) -> Result<Vec<ImportedPlaylist>, String> {
    let file = File::open(path).map_err(|_| "Cannot open the selected playlist export.".to_string())?;
    if !file.metadata().map_err(|_| "Cannot inspect the playlist export.".to_string())?.is_file() {
        return Err("Choose a regular playlist export file.".into());
    }
    let mut bytes = Vec::new();
    file.take((MAX_EXPORT_BYTES + 1) as u64).read_to_end(&mut bytes)
        .map_err(|_: io::Error| "Cannot read the selected playlist export.".to_string())?;
    parse_export(&bytes)
}

/// Parse UTF-8 CSV or JSON without retaining any unknown account or stream fields.
pub fn parse_export(bytes: &[u8]) -> Result<Vec<ImportedPlaylist>, String> {
    if bytes.len() > MAX_EXPORT_BYTES {
        return Err("Playlist export exceeds the 8 MiB limit.".into());
    }
    let text = std::str::from_utf8(bytes)
        .map_err(|_| "Playlist export must be UTF-8 text.".to_string())?
        .trim_start_matches('\u{feff}');
    if text.contains('\0') { return Err("Playlist export contains a NUL byte.".into()); }
    let trimmed = text.trim();
    if trimmed.is_empty() { return Err("Playlist export is empty.".into()); }
    let result = if trimmed.starts_with('{') || trimmed.starts_with('[') {
        parse_json(trimmed)?
    } else {
        vec![parse_csv(text)?]
    };
    if result.iter().all(|p| p.tracks.is_empty()) {
        return Err("No usable song titles and artists were found in the playlist export.".into());
    }
    Ok(result)
}

// RFC 4180-style comma CSV with escaped quotes, quoted commas, empty cells, LF/CRLF.
// Unknown columns are never returned. Invalid quote syntax is rejected rather
// than guessed, and allocation is bounded by bytes, fields and rows.
fn csv_cells(text: &str) -> Result<Vec<Vec<String>>, String> {
    let mut rows = Vec::new();
    let mut row = Vec::new();
    let mut cell = String::new();
    let mut chars = text.chars().peekable();
    let mut quoted = false;
    let mut after_quote = false;
    let mut cell_started = false;

    fn push_cell(row: &mut Vec<String>, cell: &mut String) -> Result<(), String> {
        if row.len() >= MAX_COLUMNS { return Err("Playlist CSV has too many columns.".into()); }
        row.push(std::mem::take(cell));
        Ok(())
    }
    fn push_row(rows: &mut Vec<Vec<String>>, row: &mut Vec<String>) -> Result<(), String> {
        // Ignore entirely blank lines, but do not drop blank cells in real rows.
        if row.iter().all(|c| c.trim().is_empty()) { row.clear(); return Ok(()); }
        if rows.len() >= MAX_TRACKS + 1 { return Err("Playlist export exceeds the 10,000-track limit.".into()); }
        rows.push(std::mem::take(row));
        Ok(())
    }

    while let Some(c) = chars.next() {
        if quoted {
            if c == '"' {
                if chars.peek() == Some(&'"') {
                    chars.next();
                    cell.push('"');
                } else {
                    quoted = false;
                    after_quote = true;
                }
            } else {
                cell.push(c);
            }
        } else if after_quote && !matches!(c, ',' | '\n' | '\r') {
            return Err("Malformed quoted cell in playlist CSV.".into());
        } else {
            match c {
                '"' if !cell_started => { quoted = true; cell_started = true; }
                '"' => return Err("Unexpected quote in playlist CSV.".into()),
                ',' => {
                    push_cell(&mut row, &mut cell)?;
                    cell_started = false;
                    after_quote = false;
                }
                '\n' | '\r' => {
                    if c == '\r' && chars.peek() == Some(&'\n') { chars.next(); }
                    push_cell(&mut row, &mut cell)?;
                    push_row(&mut rows, &mut row)?;
                    cell_started = false;
                    after_quote = false;
                }
                _ => { cell.push(c); cell_started = true; }
            }
        }
        if cell.len() > MAX_FIELD_BYTES {
            return Err("A playlist CSV field exceeds the 8 KiB limit.".into());
        }
    }
    if quoted { return Err("Unclosed quoted cell in playlist CSV.".into()); }
    if cell_started || !row.is_empty() || after_quote {
        push_cell(&mut row, &mut cell)?;
        push_row(&mut rows, &mut row)?;
    }
    Ok(rows)
}

fn header_key(s: &str) -> String {
    s.chars().filter(|c| c.is_ascii_alphanumeric()).map(|c| c.to_ascii_lowercase()).collect()
}

fn parse_csv(text: &str) -> Result<ImportedPlaylist, String> {
    let mut rows = csv_cells(text)?.into_iter();
    let header = rows.next().ok_or_else(|| "Playlist CSV is missing its header.".to_string())?;
    let keys: Vec<String> = header.iter().map(|s| header_key(s)).collect();
    let column = |aliases: &[&str]| -> Result<Option<usize>, String> {
        // Aliases are ordered, because exports sometimes include both ID and URI.
        for key in aliases {
            let mut indices = keys.iter().enumerate().filter(|(_, k)| k.as_str() == *key);
            if let Some((i, _)) = indices.next() {
                if indices.next().is_some() {
                    return Err(format!("Playlist CSV contains duplicate '{}' columns.", key));
                }
                return Ok(Some(i));
            }
        }
        Ok(None)
    };
    let title = column(&["trackname", "tracktitle", "songname", "title", "name"])?
        .ok_or_else(|| "Playlist CSV requires a Track Name or Title column.".to_string())?;
    let artist = column(&["artistnames", "artistname", "trackartists", "artists", "artist"])?
        .ok_or_else(|| "Playlist CSV requires an Artist Name(s) or Artist column.".to_string())?;
    let album = column(&["albumname", "albumtitle", "album"])?;
    let uri = column(&["trackuri", "spotifyuri", "trackid", "spotifytrackid", "spotifyid", "spotifyurl", "uri", "id"])?;
    let duration = column(&["durationms", "trackdurationms"])?;
    let playlist = column(&["playlistname", "playlist"])?;
    let mut imported = ImportedPlaylist { name: DEFAULT_PLAYLIST_NAME.into(), tracks: Vec::new(), skipped: 0 };
    for row in rows {
        if row.len() != header.len() {
            return Err("Playlist CSV contains a row with an unexpected number of columns.".into());
        }
        if let Some(col) = playlist {
            let n = name(row.get(col).map(String::as_str));
            if imported.tracks.is_empty() && imported.skipped == 0 { imported.name = n; }
            else if imported.name != n {
                return Err("CSV contains multiple playlist names; export each playlist separately.".into());
            }
        }
        let get = |i: Option<usize>| i.and_then(|j| row.get(j)).map(String::as_str);
        let id = get(uri);
        if id.is_some_and(|s| s.starts_with("spotify:episode:") || s.starts_with("https://open.spotify.com/episode/")) {
            imported.skipped += 1;
            continue;
        }
        match make_track(&row[title], &row[artist], get(album), id, get(duration).and_then(milliseconds)) {
            Some(track) => imported.tracks.push(track),
            None => imported.skipped += 1,
        }
    }
    Ok(imported)
}

fn get_text<'a>(value: &'a Value, keys: &[&str]) -> Option<&'a str> {
    keys.iter().find_map(|key| value.get(*key).and_then(Value::as_str))
}

fn json_artist(value: &Value) -> Option<String> {
    if let Some(raw) = get_text(value, &["artistName", "artistNames", "artist", "artists", "Artist Name(s)", "Artist"]) {
        return clean(raw);
    }
    let list = value.get("artists")?.as_array()?;
    if list.is_empty() || list.len() > 32 { return None; }
    let names: Option<Vec<String>> = list.iter().map(|artist| {
        artist.as_str().or_else(|| get_text(artist, &["name", "artistName"])).and_then(clean)
    }).collect();
    clean(&names?.join("; "))
}

fn json_track(row: &Value) -> Option<ImportedTrack> {
    // Spotify's account-data playlist items include an optional "episode" and
    // API-shaped items may be {"track": null}. Neither is a song to resolve.
    let track = if let Some(nested) = row.get("track") { nested } else { row };
    if !track.is_object() || get_text(track, &["type"]).is_some_and(|t| t != "track") {
        return None;
    }
    let title = get_text(track, &["trackName", "track_name", "title", "name", "Track Name"])?;
    let artist = json_artist(track)?;
    let album = get_text(track, &["albumName", "album_name", "album", "Album Name"])
        .or_else(|| track.get("album").and_then(|a| get_text(a, &["name", "albumName"])));
    let uri = get_text(track, &["trackUri", "track_uri", "spotifyId", "spotify_id", "uri", "trackId", "track_id", "id"]);
    if uri.is_some_and(|s| s.starts_with("spotify:episode:") || s.starts_with("https://open.spotify.com/episode/")) { return None; }
    let duration = ["duration_ms", "durationMs", "durationMillis", "Duration (ms)"].iter()
        .find_map(|key| track.get(*key).and_then(|d| d.as_u64().or_else(|| d.as_str().and_then(milliseconds))));
    make_track(title, &artist, album, uri, duration)
}

fn json_items(value: &Value) -> Option<&Vec<Value>> {
    value.as_array()
        .or_else(|| value.get("items").and_then(Value::as_array))
        .or_else(|| value.get("tracks").and_then(Value::as_array))
        .or_else(|| value.get("tracks").and_then(|v| v.get("items")).and_then(Value::as_array))
}

fn parse_json(text: &str) -> Result<Vec<ImportedPlaylist>, String> {
    let root: Value = serde_json::from_str(text)
        .map_err(|_| "Playlist JSON is malformed or nested too deeply.".to_string())?;
    let containers: Vec<&Value> = match root.get("playlists") {
        Some(value) => value.as_array()
            .ok_or_else(|| "Playlist JSON 'playlists' must be an array.".to_string())?
            .iter().collect(),
        None => vec![&root],
    };
    if containers.len() > MAX_PLAYLISTS { return Err("Playlist export contains more than 100 playlists.".into()); }
    let mut total = 0usize;
    let mut imported = Vec::new();
    for value in containers {
        let rows = json_items(value)
            .ok_or_else(|| "Playlist JSON requires an items or tracks array.".to_string())?;
        total = total.checked_add(rows.len()).filter(|n| *n <= MAX_TRACKS)
            .ok_or_else(|| "Playlist export exceeds the 10,000-track limit.".to_string())?;
        let mut playlist = ImportedPlaylist {
            name: name(get_text(value, &["name", "playlistName", "playlist_name", "title"])),
            tracks: Vec::new(),
            skipped: 0,
        };
        for row in rows {
            match json_track(row) {
                Some(track) => playlist.tracks.push(track),
                None => playlist.skipped += 1,
            }
        }
        imported.push(playlist);
    }
    Ok(imported)
}

/// Canonical text only: normalize equivalent Unicode spellings, lower-case, and
/// collapse whitespace. No fuzzy, substring, phonetic, or artist-only guessing.
fn normalize(s: &str) -> String {
    let normalized: String = s.nfkc().flat_map(char::to_lowercase).collect();
    normalized.split_whitespace().collect::<Vec<_>>().join(" ")
}

fn normalize_artist(s: &str) -> String {
    // Spotify artist arrays and common exports join labels with semicolon.
    // Preserve commas and ampersands within artist names, and match only explicit
    // multi-artist semicolon lists exactly; do not guess the first contributor.
    s.split(';').map(normalize).collect::<Vec<_>>().join(";")
}

// Each exact title/artist and title/artist/album index is sorted once by
// duration. Binary range selection prevents adversarial exports from repeatedly
// rescanning an entire library of identically titled recordings.
#[derive(Default)]
struct LocalCandidates<'a> {
    all: Vec<&'a LocalTrackMeta<'a>>,
    by_album: HashMap<String, Vec<&'a LocalTrackMeta<'a>>>,
}

fn duration_key(local: &LocalTrackMeta<'_>) -> u64 {
    local.duration_ms.unwrap_or(0)
}

fn candidate_match<'a>(candidates: &[&'a LocalTrackMeta<'a>], wanted: Option<u64>) -> TrackMatch {
    let selected = match wanted {
        None => candidates,
        Some(expected) => {
            let minimum = expected.saturating_sub(DURATION_TOLERANCE_MS).max(1);
            let maximum = expected.saturating_add(DURATION_TOLERANCE_MS);
            let start = candidates.partition_point(|local| duration_key(local) < minimum);
            let end = candidates.partition_point(|local| duration_key(local) <= maximum);
            &candidates[start..end]
        }
    };
    // Even when the caller repeats the same local index entry, count it as one.
    let Some(first) = selected.first() else { return TrackMatch::Missing; };
    if selected.iter().skip(1).any(|candidate| candidate.id != first.id) {
        TrackMatch::Ambiguous
    } else {
        TrackMatch::Matched(first.id.to_owned())
    }
}

/// Match exact normalized title AND artist. When supplied, require known album
/// and duration metadata to agree; if metadata is unknown or multiple candidates
/// remain, refuse to guess. Never return Spotify IDs as playable local IDs.
pub fn match_playlist<'a>(playlist: &ImportedPlaylist, locals: &'a [LocalTrackMeta<'a>]) -> MatchReport {
    let mut by_key: HashMap<(String, String), LocalCandidates<'a>> = HashMap::new();
    for local in locals {
        if local.id.is_empty() || local.title.trim().is_empty() || local.artist.trim().is_empty() { continue; }
        let group = by_key.entry((normalize(local.title), normalize_artist(local.artist))).or_default();
        group.all.push(local);
        if !local.album.trim().is_empty() {
            group.by_album.entry(normalize(local.album)).or_default().push(local);
        }
    }
    for group in by_key.values_mut() {
        group.all.sort_unstable_by_key(|local| duration_key(local));
        for album in group.by_album.values_mut() {
            album.sort_unstable_by_key(|local| duration_key(local));
        }
    }
    let mut report = MatchReport::default();
    for track in &playlist.tracks {
        let key = (normalize(&track.title), normalize_artist(&track.artist));
        let row = match by_key.get(&key) {
            Some(group) => {
                let candidates = match &track.album {
                    Some(album) => group.by_album.get(&normalize(album)).map(Vec::as_slice).unwrap_or(&[]),
                    None => group.all.as_slice(),
                };
                candidate_match(candidates, track.duration_ms)
            }
            None => TrackMatch::Missing,
        };
        match &row {
            TrackMatch::Matched(id) => {
                report.matched += 1;
                report.matched_ids.push(id.clone());
            }
            TrackMatch::Missing => report.missing += 1,
            TrackMatch::Ambiguous => report.ambiguous += 1,
        }
        report.rows.push(row);
    }
    report
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn exportify_csv_quotes_and_crlf_preserve_metadata_only() {
        let source = "\u{feff}Track URI,Track Name,Album Name,Artist Name(s),Duration (ms),Added By\r\nspotify:track:0123456789012345678901,\"Fixture, \"\"alpha\"\"\",Example Release,\"Artist A; Artist B\",123000,private-user\r\nspotify:episode:xyz,Podcast,Show,Speaker,4000,private-user\n";
        let playlists = parse_export(source.as_bytes()).unwrap();
        assert_eq!(playlists[0].skipped, 1);
        assert_eq!(playlists[0].tracks[0].title, "Fixture, \"alpha\"");
        assert_eq!(playlists[0].tracks[0].artist, "Artist A; Artist B");
        assert_eq!(playlists[0].tracks[0].album.as_deref(), Some("Example Release"));
        assert_eq!(playlists[0].tracks[0].spotify_id.as_deref(), Some("0123456789012345678901"));
        assert_eq!(playlists[0].tracks[0].duration_ms, Some(123000));
    }

    #[test]
    fn account_data_json_multiple_playlists_and_api_shape() {
        let json = br#"{"playlists":[{"name":"Synthetic A","items":[{"track":{"trackName":"Fixture 1","artistName":"Artist A","albumName":"Release A","trackUri":"spotify:track:0123456789012345678901"}},{"track":null,"episode":{"name":"Skip me"}}]},{"name":"Synthetic B","tracks":{"items":[{"track":{"name":"Fixture 2","artists":[{"name":"Artist A"},{"name":"Artist B"}],"album":{"name":"Release B"},"duration_ms":90000,"id":"abcdefghijklmnopqrstuv","preview_url":"https://example.invalid/not-used"}}]}}]}"#;
        let playlists = parse_export(json).unwrap();
        assert_eq!(playlists.len(), 2);
        assert_eq!(playlists[0].name, "Synthetic A");
        assert_eq!(playlists[0].skipped, 1);
        assert_eq!(playlists[1].tracks[0].artist, "Artist A; Artist B");
        assert_eq!(playlists[1].tracks[0].duration_ms, Some(90000));
        assert_eq!(playlists[1].tracks[0].album.as_deref(), Some("Release B"));
    }

    #[test]
    fn malformed_and_bounded_input() {
        for bad in [
            b"Title,Artist\nunterminated,\"x".as_slice(),
            b"Title,Title,Artist\nx,y,z".as_slice(),
            b"Title,Artist\nx".as_slice(),
            b"Title,Artist\nx,\0".as_slice(),
            b"Title\nx\n".as_slice(),
            b"[invalid".as_slice(),
            b"\xff".as_slice(),
        ] {
            assert!(parse_export(bad).is_err(), "{:?}", bad);
        }
        assert!(parse_export(&vec![b'a'; MAX_EXPORT_BYTES + 1]).is_err());
        let big = format!("Title,Artist\n{},Artist", "x".repeat(MAX_FIELD_BYTES + 1));
        assert!(parse_export(big.as_bytes()).is_err());
    }

    #[test]
    fn matching_is_exact_ordered_and_never_uses_spotify_id_as_path() {
        let json = br#"[{"title":" Fixture  A ","artist":"artist a","album":"Release","durationMs":120000,"id":"0123456789012345678901"},{"title":"Fixture B","artist":"Artist B"},{"title":"Fixture A","artist":"Artist A","album":"Release","durationMs":120000},{"title":"Fixture C","artist":"Artist C"}]"#;
        let parsed = parse_export(json).unwrap();
        let locals = [
            LocalTrackMeta { id: "local:a", title: "Fixture A", artist: "ARTIST A", album: "Release", duration_ms: Some(119000) },
            LocalTrackMeta { id: "local:b1", title: "Fixture B", artist: "Artist B", album: "", duration_ms: None },
            LocalTrackMeta { id: "local:b2", title: "Fixture B", artist: "Artist B", album: "", duration_ms: None },
            LocalTrackMeta { id: "local:c", title: "Fixture C (Live)", artist: "Artist C", album: "", duration_ms: None },
            LocalTrackMeta { id: "local:other", title: "Fixture A", artist: "Artist A", album: "Other Release", duration_ms: Some(120000) },
        ];
        let report = match_playlist(&parsed[0], &locals);
        assert_eq!(report.rows, vec![TrackMatch::Matched("local:a".into()), TrackMatch::Ambiguous,
            TrackMatch::Matched("local:a".into()), TrackMatch::Missing]);
        assert_eq!(report.matched_ids, vec!["local:a", "local:a"]);
        assert_eq!((report.matched, report.ambiguous, report.missing), (2, 1, 1));
    }

    #[test]
    fn duration_and_album_provided_require_known_agreement() {
        let csv = b"Track Name,Artist,Album,Duration (ms)\nFixture,Artist,Album,120000";
        let parsed = parse_export(csv).unwrap();
        let locals = [
            LocalTrackMeta { id: "local:no-duration", title: "Fixture", artist: "Artist", album: "Album", duration_ms: None },
            LocalTrackMeta { id: "local:wrong-duration", title: "Fixture", artist: "Artist", album: "Album", duration_ms: Some(122001) },
            LocalTrackMeta { id: "local:no-album", title: "Fixture", artist: "Artist", album: "", duration_ms: Some(120000) },
            LocalTrackMeta { id: "local:match", title: "Fixture", artist: "Artist", album: "Album", duration_ms: Some(122000) },
        ];
        assert_eq!(match_playlist(&parsed[0], &locals).matched_ids, vec!["local:match"]);
    }
}
