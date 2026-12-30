// Explicit public HTTPS audio-file links and a user-connected same-origin JSON
// catalog. No service client, extractor, proxy, or download feature. Only an
// explicit catalog refresh fetches metadata; audio opens at playback time.
use crate::audio::stream::StreamBuffer;
use crate::backend::{Playable, StreamMeta};
use mochy_core::local::LocalTrack;
use reqwest::{header, redirect, Client, Url};
use std::fs::{self, File};
use std::io::{Read, Write};
use std::net::{IpAddr, Ipv4Addr, SocketAddr, ToSocketAddrs};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::{Duration, SystemTime, UNIX_EPOCH};
use tokio::sync::Semaphore;

const MAX_URL: usize = 2048;
const MAX_LINKS: usize = 1000;
const MAX_REGISTRY: u64 = 4 * 1024 * 1024;
const MAX_CATALOG_BYTES: usize = 1024 * 1024;
const MAX_CATALOG_STORE: usize = 4 * 1024 * 1024;
const MAX_CATALOG_TRACKS: usize = 1000;
pub(crate) const MAX_AUDIO_BYTES: u64 = 128 * 1024 * 1024;
const CONNECT_TIMEOUT: Duration = Duration::from_secs(8);
const HEADER_TIMEOUT: Duration = Duration::from_secs(18);
const BODY_TIMEOUT: Duration = Duration::from_secs(180);
const CHUNK_TIMEOUT: Duration = Duration::from_secs(15);
const SOURCE: &str = "direct";
const FORBIDDEN: &[&str] = &[
    "youtube.com", "youtu.be", "googlevideo.com", "ytimg.com", "spotify.com",
    "spotifycdn.com", "scdn.co", "apple.com", "mzstatic.com", "itunes.com",
    "soundcloud.com", "sndcdn.com", "tidal.com", "tidalhifi.com", "deezer.com",
    "dzcdn.net", "amazon.com", "amazonmusic.com", "music.amazon.co.uk",
    "music.amazon.in", "audiomack.com", "jiosaavn.com", "saavn.com",
    "gaana.com", "bandcamp.com", "bcbits.com", "pandora.com", "napster.com",
    "qobuz.com", "kkbox.com", "anghami.com",
];
fn suffix(host: &str, domain: &str) -> bool {
    host == domain || host.strip_suffix(domain).is_some_and(|p| p.ends_with('.'))
}
fn audio_extension(url: &Url) -> Option<String> {
    let filename = url.path_segments()?.next_back()?;
    let (_, ext) = filename.rsplit_once('.')?;
    let ext = ext.to_ascii_lowercase();
    mochy_core::local::AUDIO.contains(&ext.as_str()).then_some(ext)
}
fn validate_public_https(raw: &str) -> Result<Url, String> {
    // Clipboard may include an outer newline; interior whitespace and control
    // characters are never accepted (URL parsing can silently discard them).
    let raw = raw.trim();
    if raw.is_empty() || raw.len() > MAX_URL || raw.chars().any(|c| c.is_control() || c.is_whitespace()) {
        return Err("Copy one direct HTTPS audio-file URL, under 2048 characters.".into());
    }
    let url = Url::parse(raw).map_err(|_| "Copy one valid HTTPS audio-file URL.".to_string())?;
    if url.scheme() != "https" || url.port_or_known_default() != Some(443)
        || !url.username().is_empty() || url.password().is_some() || url.query().is_some() || url.fragment().is_some()
    {
        return Err("Only public HTTPS audio files without credentials, queries, fragments or custom ports are accepted.".into());
    }
    let host = url.domain().ok_or_else(|| "Use a public DNS hostname, not an IP address.".to_string())?;
    if !host.contains('.') || host.ends_with('.') || ["localhost", "local", "internal", "lan", "test", "invalid", "onion", "home", "arpa"].iter().any(|d| suffix(host, d))
        || FORBIDDEN.iter().any(|d| suffix(host, d))
    {
        return Err("Use a direct file that you own or are licensed to play, not a music-service or private-network URL.".into());
    }
    Ok(url)
}
pub(crate) fn validate_url(raw: &str) -> Result<Url, String> {
    let url = validate_public_https(raw)?;
    if audio_extension(&url).is_none() {
        return Err("The URL must end in a supported audio-file extension, such as .flac, .mp3, .wav, .m4a or .opus.".into());
    }
    Ok(url)
}
fn validate_catalog_url(raw: &str) -> Result<Url, String> {
    let url = validate_public_https(raw)?;
    if !url.path().to_ascii_lowercase().ends_with(".json") {
        return Err("Copy the HTTPS .json URL for your authorized online library.".into());
    }
    Ok(url)
}
fn publicly_routable_v4(ip: Ipv4Addr) -> bool {
    let [a,b,c,_] = ip.octets();
    !(ip.is_private() || ip.is_loopback() || ip.is_link_local() || ip.is_multicast()
        || ip.is_unspecified() || ip.is_broadcast() || ip.is_documentation()
        || a == 0 || a >= 224 || (a == 100 && (64..=127).contains(&b))
        || (a == 192 && b == 0 && c == 0) || (a == 192 && b == 88 && c == 99)
        || (a == 198 && (b == 18 || b == 19)))
}
// IPv4-only is deliberate: avoid private, mapped, translation, and scoped IPv6
// endpoints. DNS is resolved once, checked, and pinned in the dedicated client.
fn public_address(address: SocketAddr) -> bool {
    matches!(address.ip(), IpAddr::V4(ip) if publicly_routable_v4(ip))
}
async fn pinned_client(url: &Url, timeout: Duration) -> Result<Client, String> {
    let host = url.domain().ok_or("Invalid public audio hostname.")?.to_string();
    let host_for_lookup = host.clone();
    let addresses = tokio::time::timeout(CONNECT_TIMEOUT, tokio::task::spawn_blocking(move || {
        (host_for_lookup.as_str(), 443).to_socket_addrs().map(|iter| iter.collect::<Vec<_>>())
    })).await.map_err(|_| "Audio hostname lookup timed out.")?
        .map_err(|_| "Audio hostname lookup failed.")?.map_err(|_| "Audio hostname lookup failed.")?;
    let address = addresses.iter().copied().find(|a| public_address(*a)).ok_or("The audio host has no public IPv4 address.")?;
    Client::builder().redirect(redirect::Policy::none()).no_proxy()
        .https_only(true).connect_timeout(CONNECT_TIMEOUT).timeout(timeout)
        .resolve(&host, address).build().map_err(|_| "Couldn't set up secure HTTPS access.".into())
}
fn id_for(url: &Url) -> String {
    let mut hash: u64 = 0xcbf29ce484222325;
    for b in url.as_str().as_bytes() {
        hash ^= *b as u64;
        hash = hash.wrapping_mul(0x100000001b3);
    }
    format!("direct-{hash:016x}")
}
fn audio_mime(mime: &str) -> bool {
    let kind = mime.split(';').next().unwrap_or("").trim().to_ascii_lowercase();
    matches!(kind.as_str(), "audio/flac" | "audio/x-flac" | "audio/mpeg" | "audio/mp3"
        | "audio/mp4" | "audio/x-m4a" | "audio/aac" | "audio/x-aac" | "audio/alac" | "audio/wav"
        | "audio/x-wav" | "audio/wave" | "audio/vnd.wave" | "audio/ogg" | "audio/opus"
        | "audio/aiff" | "audio/x-aiff" | "application/ogg" | "application/octet-stream")
}
fn check_length(bytes: Option<u64>) -> Result<u64, String> {
    match bytes {
        Some(n) if n > 0 && n <= MAX_AUDIO_BYTES => Ok(n),
        _ => Err("The direct audio host must provide a file size up to 128 MiB.".into()),
    }
}
#[derive(Clone)]
struct Link {
    url: Url,
    id: String,
}
impl Link {
    fn new(url: Url) -> Self {
        let id = id_for(&url);
        Self { url, id }
    }
    fn catalog(url: Url) -> Self {
        let mut hash: u64 = 0xcbf29ce484222325;
        for b in b"authorized-catalog:".iter().chain(url.as_str().as_bytes()) {
            hash ^= *b as u64;
            hash = hash.wrapping_mul(0x100000001b3);
        }
        Self { id: format!("direct-{hash:016x}"), url }
    }
    fn track(&self) -> LocalTrack {
        let filename = self.url.path_segments().and_then(|mut p| p.next_back()).unwrap_or("Audio");
        let title = filename.rsplit_once('.').map(|(s, _)| s).unwrap_or(filename).replace("%20", " ");
        let title = title.chars().take(180).collect::<String>();
        LocalTrack {
            id: self.id.clone(), path: "Saved HTTPS audio link".into(),
            title: if title.is_empty() { "Authorized audio".into() } else { title },
            artist: self.url.domain().unwrap_or("Audio host").into(), album: "Online audio links".into(),
            duration: 0, track: None, mime: String::new(),
            format: format!("HTTPS · {}", audio_extension(&self.url).unwrap_or_default().to_uppercase()),
            bytes: 0, modified: 0, sample_rate: None, bit_depth: None, has_art: false, offline: false,
        }
    }
}
#[derive(Clone)]
struct CatalogTrack {
    link: Link,
    title: String,
    artist: String,
    album: String,
}
impl CatalogTrack {
    fn track(&self) -> LocalTrack {
        let mut track = self.link.track();
        track.path = "Connected online library".into();
        track.title = self.title.clone();
        if !self.artist.is_empty() { track.artist = self.artist.clone(); }
        track.album = if self.album.is_empty() { "Online library".into() } else { self.album.clone() };
        track
    }
}
#[derive(Clone)]
struct Catalog {
    source: Url,
    tracks: Vec<CatalogTrack>,
}
struct CatalogState { catalog: Option<Catalog>, writable: bool }

fn catalog_field(row: &serde_json::Value, name: &str, required: bool) -> Result<String, String> {
    match row.get(name) {
        Some(value) => {
            let text = value.as_str().ok_or("Online library metadata must contain text fields.")?.trim();
            if (required && text.is_empty()) || text.chars().count() > 200 || text.chars().any(char::is_control) {
                return Err("Online library titles, artists and albums must be at most 200 characters.".into());
            }
            Ok(text.to_string())
        }
        None if !required => Ok(String::new()),
        _ => Err("Each online library track needs a title.".into()),
    }
}
fn parse_catalog(source: Url, value: &serde_json::Value) -> Result<Catalog, String> {
    if value.get("version").and_then(serde_json::Value::as_u64) != Some(1) {
        return Err("The online library must use catalog version 1.".into());
    }
    let rows = value.get("tracks").and_then(serde_json::Value::as_array)
        .filter(|rows| rows.len() <= MAX_CATALOG_TRACKS).ok_or("Use a tracks array with up to 1000 authorized audio files.")?;
    let mut ids = std::collections::HashSet::new();
    let mut tracks = Vec::with_capacity(rows.len());
    for row in rows {
        let raw = row.get("url").and_then(serde_json::Value::as_str).ok_or("Each online library track needs an HTTPS audio-file url.")?;
        let url = validate_url(raw)?;
        if url.origin() != source.origin() {
            return Err("Every audio file in a connected library must use the same HTTPS origin as the catalog.".into());
        }
        let link = Link::catalog(url);
        if !ids.insert(link.id.clone()) { return Err("The online library contains duplicate audio links.".into()); }
        tracks.push(CatalogTrack { link, title: catalog_field(row, "title", true)?,
            artist: catalog_field(row, "artist", false)?, album: catalog_field(row, "album", false)? });
    }
    Ok(Catalog { source, tracks })
}
fn catalog_json(catalog: &Catalog) -> serde_json::Value {
    serde_json::json!({"version":1,"source":catalog.source.as_str(),"tracks":catalog.tracks.iter().map(|t| serde_json::json!({
        "title":t.title,"artist":t.artist,"album":t.album,"url":t.link.url.as_str()
    })).collect::<Vec<_>>()})
}
fn open_catalog(path: &Path) -> CatalogState {
    match File::open(path) {
        Ok(file) => {
            let mut bytes = Vec::new();
            let value = file.take(MAX_CATALOG_STORE as u64 + 1).read_to_end(&mut bytes).ok()
                .filter(|_| bytes.len() <= MAX_CATALOG_STORE)
                .and_then(|_| serde_json::from_slice::<serde_json::Value>(&bytes).ok());
            let parsed = value.as_ref().and_then(|v| {
                if v.is_null() { return Some(None); }
                let source = validate_catalog_url(v.get("source")?.as_str()?).ok()?;
                parse_catalog(source, v).ok().map(Some)
            });
            match parsed {
                Some(catalog) => CatalogState { catalog, writable: true },
                None => CatalogState { catalog: None, writable: false },
            }
        }
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => CatalogState { catalog: None, writable: true },
        Err(_) => CatalogState { catalog: None, writable: false },
    }
}
fn atomic_store(path: &Path, bytes: &[u8], name: &str) -> Result<(), String> {
    let directory = path.parent().ok_or("Couldn't find the profile's settings folder.")?;
    fs::create_dir_all(directory).map_err(|_| "Couldn't open the profile's settings folder.".to_string())?;
    let nonce = SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_nanos();
    let temp = directory.join(format!(".{name}-{}-{nonce}.tmp", std::process::id()));
    let result = (|| -> std::io::Result<()> {
        let mut file = File::create_new(&temp)?;
        file.write_all(bytes)?;
        file.sync_all()?;
        drop(file);
        fs::rename(&temp, path)
    })();
    if result.is_err() {
        let _ = fs::remove_file(temp);
        return Err("Couldn't save your online library; the previous data was kept.".into());
    }
    Ok(())
}
struct Registry { entries: Vec<Link>, writable: bool }
pub(crate) struct AuthorizedStreams {
    path: PathBuf,
    state: Mutex<Registry>,
    gate: Arc<Semaphore>,
    catalog_path: PathBuf,
    catalog: Mutex<CatalogState>,
    catalog_gate: Semaphore,
}
impl AuthorizedStreams {
    pub(crate) fn open(profile: &Path) -> Arc<Self> {
        let path = profile.join("AuthorizedAudioLinks.json");
        let (entries, writable) = match File::open(&path) {
            Ok(file) => {
                let mut bytes = Vec::new();
                let parsed = file.take(MAX_REGISTRY + 1).read_to_end(&mut bytes).ok()
                    .filter(|_| bytes.len() as u64 <= MAX_REGISTRY)
                    .and_then(|_| serde_json::from_slice::<Vec<String>>(&bytes).ok())
                    .filter(|urls| urls.len() <= MAX_LINKS);
                if let Some(urls) = parsed {
                    let mut links: Vec<Link> = Vec::new();
                    let mut valid = true;
                    for raw in urls {
                        match validate_url(&raw) {
                            Ok(url) => {
                                let link = Link::new(url);
                                if links.iter().any(|old| old.id == link.id) { valid = false; break; }
                                links.push(link);
                            }
                            Err(_) => { valid = false; break; }
                        }
                    }
                    if valid { (links, true) } else { (Vec::new(), false) }
                } else { (Vec::new(), false) }
            }
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => (Vec::new(), true),
            Err(_) => (Vec::new(), false),
        };
        let catalog_path = profile.join("AuthorizedOnlineLibrary.json");
        let catalog = Mutex::new(open_catalog(&catalog_path));
        Arc::new(Self { path, state: Mutex::new(Registry { entries, writable }), gate: Arc::new(Semaphore::new(2)),
            catalog_path, catalog, catalog_gate: Semaphore::new(1) })
    }
    pub(crate) fn tracks(&self) -> Vec<LocalTrack> {
        let mut tracks: Vec<LocalTrack> = self.state.lock().map(|s| s.entries.iter().map(Link::track).collect()).unwrap_or_default();
        if let Ok(catalog) = self.catalog.lock() {
            if let Some(catalog) = &catalog.catalog { tracks.extend(catalog.tracks.iter().map(CatalogTrack::track)); }
        }
        tracks
    }
    fn persist_catalog(&self, catalog: Option<&Catalog>) -> Result<(), String> {
        let value = catalog.map(catalog_json).unwrap_or(serde_json::Value::Null);
        let bytes = serde_json::to_vec(&value).map_err(|_| "Couldn't save the online library.")?;
        if bytes.len() > MAX_CATALOG_STORE { return Err("The online library is too large to save.".into()); }
        atomic_store(&self.catalog_path, &bytes, "online-library")
    }
    fn install_catalog(&self, catalog: Catalog) -> Result<usize, String> {
        let mut state = self.catalog.lock().map_err(|_| "Couldn't access your online library.")?;
        if !state.writable { return Err("The previous online library couldn't be read; it has been preserved.".into()); }
        let count = catalog.tracks.len();
        self.persist_catalog(Some(&catalog))?;
        state.catalog = Some(catalog);
        Ok(count)
    }
    pub(crate) fn disconnect_catalog(&self) -> Result<(), String> {
        let _permit = self.catalog_gate.try_acquire().map_err(|_| "Wait until the online library refresh finishes.")?;
        let mut state = self.catalog.lock().map_err(|_| "Couldn't access your online library.")?;
        if !state.writable { return Err("The previous online library couldn't be read; it has been preserved.".into()); }
        self.persist_catalog(None)?;
        state.catalog = None;
        Ok(())
    }
    pub(crate) async fn connect_catalog(&self, raw: &str) -> Result<usize, String> {
        // One explicit refresh at a time; no automatic fetching or polling.
        let _permit = self.catalog_gate.try_acquire().map_err(|_| "An online library refresh is already in progress.")?;
        let source = validate_catalog_url(raw)?;
        let client = pinned_client(&source, Duration::from_secs(30)).await?;
        let response = tokio::time::timeout(HEADER_TIMEOUT, client.get(source.clone())
            .header(header::ACCEPT, "application/json").header(header::ACCEPT_ENCODING, "identity").send()).await
            .map_err(|_| "The online library host took too long to answer.")?
            .map_err(|_| "Couldn't fetch the authorized online library securely.")?;
        if response.status() != reqwest::StatusCode::OK {
            return Err("The online library host must return a JSON file directly; redirects are disabled.".into());
        }
        if response.headers().get(header::CONTENT_ENCODING).is_some_and(|v| v.to_str().ok() != Some("identity")) {
            return Err("Encoded online library responses are not supported.".into());
        }
        let json = response.headers().get(header::CONTENT_TYPE).and_then(|v| v.to_str().ok())
            .is_some_and(|v| v.split(';').next().unwrap_or("").trim().eq_ignore_ascii_case("application/json"));
        if !json || response.content_length().is_some_and(|n| n > MAX_CATALOG_BYTES as u64) {
            return Err("Use an application/json catalog under 1 MiB.".into());
        }
        let mut response = response;
        let mut bytes = Vec::new();
        while let Some(chunk) = tokio::time::timeout(CHUNK_TIMEOUT, response.chunk()).await
            .map_err(|_| "Online library fetch timed out.")?
            .map_err(|_| "Couldn't read the online library.")? {
            if bytes.len().saturating_add(chunk.len()) > MAX_CATALOG_BYTES { return Err("The online library exceeds 1 MiB.".into()); }
            bytes.extend_from_slice(&chunk);
        }
        let value = serde_json::from_slice::<serde_json::Value>(&bytes).map_err(|_| "The online library contains invalid JSON.")?;
        let catalog = parse_catalog(source, &value)?;
        self.install_catalog(catalog)
    }
    fn find_link(&self, id: &str) -> Option<Link> {
        if let Ok(state) = self.state.lock() {
            if let Some(entry) = state.entries.iter().find(|entry| entry.id == id) { return Some(entry.clone()); }
        }
        self.catalog.lock().ok()?.catalog.as_ref()?.tracks.iter().find(|entry| entry.link.id == id).map(|entry| entry.link.clone())
    }
    fn persist(&self, entries: &[Link]) -> Result<(), String> {
        let bytes = serde_json::to_vec(&entries.iter().map(|entry| entry.url.as_str()).collect::<Vec<_>>())
            .map_err(|_| "Couldn't save your audio links.".to_string())?;
        let directory = self.path.parent().ok_or("Couldn't find the profile's settings folder.")?;
        fs::create_dir_all(directory).map_err(|_| "Couldn't open the profile's settings folder.".to_string())?;
        let nonce = SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_nanos();
        let temp = directory.join(format!(".audio-links-{}-{nonce}.tmp", std::process::id()));
        let result = (|| -> std::io::Result<()> {
            let mut file = File::create_new(&temp)?;
            file.write_all(&bytes)?;
            file.sync_all()?;
            drop(file);
            fs::rename(&temp, &self.path)
        })();
        if result.is_err() {
            let _ = fs::remove_file(temp);
            return Err("Couldn't save your audio links. Existing links were kept.".into());
        }
        Ok(())
    }
    pub(crate) fn add(&self, raw: &str) -> Result<bool, String> {
        let entry = Link::new(validate_url(raw)?);
        let mut s = self.state.lock().map_err(|_| "Couldn't access your audio links.")?;
        if !s.writable { return Err("The audio-link registry couldn't be read; it has been preserved.".into()); }
        if let Some(existing) = s.entries.iter().find(|old| old.id == entry.id) {
            return if existing.url == entry.url { Ok(false) } else { Err("Conflicting saved audio link.".into()) };
        }
        if s.entries.len() >= MAX_LINKS { return Err("Audio-link library is full (1000 links).".into()); }
        let mut next = s.entries.clone();
        next.push(entry);
        self.persist(&next)?;
        s.entries = next;
        Ok(true)
    }
    pub(crate) fn remove(&self, id: &str) -> Result<(), String> {
        {
            let mut state = self.catalog.lock().map_err(|_| "Couldn't access your online library.")?;
            if let Some(catalog) = &state.catalog {
                if catalog.tracks.iter().any(|track| track.link.id == id) {
                    if !state.writable { return Err("The previous online library couldn't be read; it has been preserved.".into()); }
                    let mut next = catalog.clone();
                    next.tracks.retain(|entry| entry.link.id != id);
                    self.persist_catalog(Some(&next))?;
                    state.catalog = Some(next);
                    return Ok(());
                }
            }
        }
        let mut s = self.state.lock().map_err(|_| "Couldn't access your audio links.")?;
        if !s.writable { return Err("The audio-link registry couldn't be read; it has been preserved.".into()); }
        let mut next = s.entries.clone();
        next.retain(|entry| entry.id != id);
        self.persist(&next)?;
        s.entries = next;
        Ok(())
    }
    pub(crate) async fn play(&self, id: &str) -> Result<Playable, String> {
        let link = self.find_link(id).ok_or("This audio link is no longer saved on this device.")?;
        // Revalidation on playback also checks the stored registry, not metadata
        // imported from a playlist, backup, or any external catalog.
        let url = validate_url(link.url.as_str())?;
        let permit = tokio::time::timeout(HEADER_TIMEOUT, self.gate.clone().acquire_owned()).await
            .map_err(|_| "Too many active audio streams. Try again.")?.map_err(|_| "Audio streaming is unavailable.")?;
        let client = pinned_client(&url, BODY_TIMEOUT).await?;
        let response = tokio::time::timeout(HEADER_TIMEOUT, client.get(url)
            .header(header::ACCEPT, "audio/*, application/ogg, application/octet-stream")
            .header(header::ACCEPT_ENCODING, "identity").send()).await
            .map_err(|_| "The audio host took too long to answer.")?
            .map_err(|_| "Couldn't connect securely to the audio host.")?;
        if response.status() != reqwest::StatusCode::OK {
            return Err("The audio host did not serve a direct audio file (redirects are disabled).".into());
        }
        if response.headers().get(header::CONTENT_ENCODING).is_some_and(|v| v.to_str().ok() != Some("identity")) {
            return Err("Encoded HTTP responses are not supported for direct audio.".into());
        }
        let mime = response.headers().get(header::CONTENT_TYPE).and_then(|v| v.to_str().ok()).filter(|v| audio_mime(v))
            .map(ToString::to_string).ok_or("The audio host did not return a supported audio content type.")?;
        let total = check_length(response.content_length())?;
        let buffer = StreamBuffer::new();
        buffer.set_total(total);
        let download = buffer.clone();
        tokio::spawn(async move {
            let _permit = permit;
            let mut response = response;
            let mut received = 0u64;
            let mut ok = false;
            while !download.dropped() && Arc::strong_count(&download) > 1 {
                match tokio::time::timeout(CHUNK_TIMEOUT, response.chunk()).await {
                    Ok(Ok(Some(chunk))) => {
                        let Some(next) = received.checked_add(chunk.len() as u64).filter(|n| *n <= total && *n <= MAX_AUDIO_BYTES) else { break };
                        if download.dropped() || Arc::strong_count(&download) <= 1 { break; }
                        download.push(&chunk);
                        received = next;
                    }
                    Ok(Ok(None)) => { ok = received == total; break; }
                    _ => break,
                }
            }
            download.finish(ok);
        });
        Ok(Playable { buffer, duration: None, loudness_db: None, meta: StreamMeta {
            provider: "Authorized HTTPS audio".into(), codec: String::new(), mime: Some(mime),
            file_size: Some(total), media_id: id.to_string(), ..StreamMeta::default()
        } })
    }
}

pub(crate) fn is_direct_id(id: &str) -> bool {
    id.strip_prefix("direct-").is_some_and(|s| s.len() == 16 && s.bytes().all(|b| b.is_ascii_hexdigit()))
}
pub(crate) fn direct_source() -> &'static str { SOURCE }

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn only_explicit_public_https_audio_file_urls() {
        for url in ["https://audio.example.org/fixture.flac", "https://audio.example.org/a%20b.opus"] {
            assert!(validate_url(url).is_ok());
        }
        for url in ["http://audio.example.org/a.mp3","https://user@audio.example.org/a.mp3",
            "https://audio.example.org/a.mp3?token=xyz","https://audio.example.org/a.mp3#x",
            "https://audio.example.org:8443/a.mp3","https://127.0.0.1/a.mp3","https://[::1]/a.mp3",
            "https://host.local/a.mp3","https://youtube.com/file.mp3","https://x.googlevideo.com/file.flac",
            "https://spotify.com/file.mp3","https://audio.example.org/watch","https://audio.example.org/playlist.m3u8",
            "https://audio.example.org/a.mp3\nhttps://audio.example.org/b.mp3"] {
            assert!(validate_url(url).is_err(), "accepted unsafe fixture: {url}");
        }
    }
    #[test]
    fn address_and_body_bounds() {
        for ip in ["127.0.0.1","10.0.0.1","169.254.169.254","100.64.0.1","192.168.1.1","198.18.0.1","192.0.2.1","224.0.0.1"] {
            assert!(!publicly_routable_v4(ip.parse().unwrap()));
        }
        assert!(publicly_routable_v4("93.184.216.34".parse().unwrap()));
        assert!(!public_address("[::ffff:127.0.0.1]:443".parse().unwrap()));
        assert!(audio_mime("audio/flac"));assert!(!audio_mime("text/html"));assert!(!audio_mime("application/vnd.apple.mpegurl"));
        assert!(check_length(Some(1)).is_ok());assert!(check_length(None).is_err());assert!(check_length(Some(MAX_AUDIO_BYTES+1)).is_err());
    }
    #[test]
    fn catalog_validates_metadata_origin_and_no_direct_service_urls() {
        let source = validate_catalog_url("https://audio.example.org/library.json").unwrap();
        let good = serde_json::json!({"version":1,"tracks":[
            {"title":"Fixture A","artist":"Fixture","album":"Test","url":"https://audio.example.org/a.flac"},
            {"title":"Fixture B","url":"https://audio.example.org/b.wav"}
        ]});
        let parsed = parse_catalog(source.clone(), &good).unwrap();
        assert_eq!(parsed.tracks[0].track().title, "Fixture A");
        assert_eq!(parsed.tracks[0].track().artist, "Fixture");
        assert_eq!(parsed.tracks[0].track().song().source.as_deref(), Some(SOURCE));
        assert_ne!(parsed.tracks[0].link.id, id_for(&parsed.tracks[0].link.url));
        for bad in [
            serde_json::json!({"version":2,"tracks":[]}),
            serde_json::json!({"version":1,"tracks":[{"title":"Fixture","url":"https://other.example.org/a.flac"}]}),
            serde_json::json!({"version":1,"tracks":[{"title":"Fixture","url":"https://audio.example.org/a.flac?token=x"}]}),
            serde_json::json!({"version":1,"tracks":[{"title":"Fixture","url":"https://audio.example.org/a.flac"},{"title":"Duplicate","url":"https://audio.example.org/a.flac"}]}),
            serde_json::json!({"version":1,"tracks":[{"artist":"Fixture","url":"https://audio.example.org/a.flac"}]})
        ] { assert!(parse_catalog(source.clone(), &bad).is_err()); }
        assert!(validate_catalog_url("https://youtube.com/catalog.json").is_err());
        assert!(validate_catalog_url("https://audio.example.org/catalog.m3u8").is_err());
    }

    #[test]
    fn catalog_replacement_reopen_remove_and_manual_links_stay_separate() {
        let root = std::env::temp_dir().join(format!("playit-catalog-test-{}-{}", std::process::id(), SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_nanos()));
        let registry = AuthorizedStreams::open(&root);
        registry.add("https://audio.example.org/manual.wav").unwrap();
        let source = validate_catalog_url("https://audio.example.org/library.json").unwrap();
        let contents = serde_json::json!({"version":1,"tracks":[{"title":"Fixture","url":"https://audio.example.org/catalog.flac"}]});
        registry.install_catalog(parse_catalog(source.clone(), &contents).unwrap()).unwrap();
        let catalog_id = registry.tracks().iter().find(|t| t.title=="Fixture").unwrap().id.clone();
        let reopened = AuthorizedStreams::open(&root);
        assert_eq!(reopened.tracks().len(), 2);
        assert!(reopened.find_link(&catalog_id).is_some());
        reopened.remove(&catalog_id).unwrap();
        assert_eq!(AuthorizedStreams::open(&root).tracks().len(), 1);
        reopened.install_catalog(parse_catalog(source, &contents).unwrap()).unwrap();
        reopened.disconnect_catalog().unwrap();
        assert_eq!(AuthorizedStreams::open(&root).tracks().len(), 1);
        let _ = fs::remove_dir_all(root);
    }

    #[test]
    fn registry_add_reload_remove_and_no_url_in_song_metadata() {
        let root = std::env::temp_dir().join(format!("playit-direct-test-{}-{}", std::process::id(), SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_nanos()));
        let registry = AuthorizedStreams::open(&root);
        assert_eq!(registry.add("https://audio.example.org/fixture.flac").unwrap(), true);
        assert_eq!(registry.add("https://audio.example.org/fixture.flac").unwrap(), false);
        let track = registry.tracks().pop().unwrap();
        assert!(is_direct_id(&track.id));assert!(!track.path.contains("example.org"));
        assert_eq!(track.song().source.as_deref(), Some(SOURCE));
        assert!(!serde_json::to_string(&track.song()).unwrap().contains("https://"));
        let reopened = AuthorizedStreams::open(&root);
        assert_eq!(reopened.tracks().len(), 1);
        reopened.remove(&track.id).unwrap();
        assert!(AuthorizedStreams::open(&root).tracks().is_empty());
        let _ = fs::remove_dir_all(root);
    }
}
