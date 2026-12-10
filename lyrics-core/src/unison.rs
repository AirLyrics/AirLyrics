use crate::manual::{ranked, search_term, Request, Track};
use reqwest::header::{HeaderValue, ETAG, IF_NONE_MATCH};
use reqwest::{Client, RequestBuilder, StatusCode, Url};
use serde::{de::DeserializeOwned, Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::VecDeque;
use std::num::NonZeroU64;
use std::sync::{Arc, Mutex};
use std::time::Duration;

const BASE_URL: &str = "https://unison.betterlyrics.org";
const USER_AGENT: &str = "AirLyrics (https://github.com/AirLyrics/AirLyrics)";
const SEARCH_LIMIT: u8 = 50;
const LOOKUP_TIMEOUT: Duration = Duration::from_secs(5);
const LOOKUP_CACHE_LIMIT: usize = 16;
const MAX_CACHED_LYRIC_BYTES: usize = 256 * 1024;

static LOOKUP_CACHE: LookupCache = LookupCache {
    entries: Mutex::new(VecDeque::new()),
};

#[derive(Clone)]
struct CachedLookup {
    url: Url,
    etag: HeaderValue,
    body: Arc<Value>,
}

#[derive(Default)]
struct LookupCache {
    entries: Mutex<VecDeque<CachedLookup>>,
}

impl LookupCache {
    fn get(&self, url: &Url) -> Option<CachedLookup> {
        self.entries
            .lock()
            .unwrap()
            .iter()
            .find(|entry| &entry.url == url)
            .cloned()
    }

    fn replace(&self, url: &Url, update: Option<CachedLookup>) {
        let mut entries = self.entries.lock().unwrap();
        entries.retain(|entry| &entry.url != url);
        if let Some(entry) = update {
            if entries.len() == LOOKUP_CACHE_LIMIT {
                entries.pop_front();
            }
            entries.push_back(entry);
        }
    }
}

#[derive(Deserialize)]
struct Response<T> {
    success: bool,
    data: Option<T>,
}

#[derive(Deserialize)]
struct UnisonTrack {
    id: NonZeroU64,
    song: String,
    artist: String,
    album: Option<String>,
    duration: Option<u32>,
}

impl From<UnisonTrack> for Track {
    fn from(track: UnisonTrack) -> Self {
        Self {
            id: track.id.to_string(),
            title: track.song,
            artist: track.artist,
            album: track.album.unwrap_or_default(),
            duration_ms: u64::from(track.duration.unwrap_or_default()) * 1_000,
            score: 0.0,
        }
    }
}

#[derive(Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
struct Submitter {
    key_id: String,
    display_name: String,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct UnisonLyric {
    #[serde(flatten)]
    track: UnisonTrack,
    video_id: String,
    submitter: Submitter,
    matched_by: Option<String>,
    format: String,
    lyrics: String,
}

pub(super) async fn request(request: &Request) -> Result<Value, String> {
    let client = Client::builder()
        .user_agent(USER_AGENT)
        .connect_timeout(Duration::from_secs(4))
        .build()
        .map_err(|_| "NativeError")?;
    request_with(&client, BASE_URL, request, &LOOKUP_CACHE).await
}

async fn request_with(
    client: &Client,
    base_url: &str,
    request: &Request,
    cache: &LookupCache,
) -> Result<Value, String> {
    let track = &request.track;
    let endpoint = format!("{base_url}/lyrics");
    let lyric = match request.operation.as_str() {
        "search" => {
            let term = search_term(track);
            if term.is_empty() {
                return Ok(json!({"ok": true, "candidates": []}));
            }
            let matches: Vec<UnisonTrack> = get(client
                .get(format!("{endpoint}/search"))
                .query(&[("q", term)])
                .query(&[("limit", SEARCH_LIMIT)]))
            .await?;
            let tracks = matches.into_iter().map(Track::from).collect();
            return Ok(json!({"ok": true, "candidates": ranked(tracks, track)}));
        }
        "fetch" => {
            let id: NonZeroU64 = track.id.parse().map_err(|_| "ParseError")?;
            let lyric: UnisonLyric = get(client.get(format!("{endpoint}/{id}"))).await?;
            if lyric.track.id != id {
                return Err("ParseError".into());
            }
            lyric
        }
        "lookup" => {
            let title = track.title.trim();
            let artist = track.artist.trim();
            if title.is_empty() || artist.is_empty() {
                return Err("NotFound".into());
            }
            let mut query = client
                .get(endpoint)
                .query(&[("song", title), ("artist", artist)]);
            let album = track.album.trim();
            if !album.is_empty() {
                query = query.query(&[("album", album)]);
            }
            let duration_seconds = track.duration_ms.saturating_add(500) / 1_000;
            if duration_seconds > 0 {
                query = query.query(&[("duration", duration_seconds)]);
            }
            return revalidate_lookup(client, query, cache).await;
        }
        _ => return Err("ParseError".into()),
    };

    Ok(lyric_json(lyric))
}

fn lyric_json(lyric: UnisonLyric) -> Value {
    json!({
        "ok": true,
        "track": Track::from(lyric.track),
        "video_id": lyric.video_id,
        "submitter": lyric.submitter,
        "matched_by": lyric.matched_by,
        "format": lyric.format,
        "lyrics": lyric.lyrics
    })
}

async fn revalidate_lookup(
    client: &Client,
    query: RequestBuilder,
    cache: &LookupCache,
) -> Result<Value, String> {
    let mut request = query
        .timeout(LOOKUP_TIMEOUT)
        .build()
        .map_err(|_| "ParseError")?;
    let url = request.url().clone();
    let cached = cache.get(&url);
    if let Some(previous) = &cached {
        request
            .headers_mut()
            .insert(IF_NONE_MATCH, previous.etag.clone());
    }

    let response = client.execute(request).await.map_err(|_| "NetworkError")?;
    if response.status() == StatusCode::NOT_MODIFIED {
        return cached
            .map(|previous| previous.body.as_ref().clone())
            .ok_or_else(|| "HttpError".into());
    }
    if response.status() == StatusCode::NOT_FOUND {
        cache.replace(&url, None);
        return Err("NotFound".into());
    }

    let etag = response.headers().get(ETAG).cloned();
    let lyric: UnisonLyric = decode_response(response).await?;
    let cacheable = lyric.lyrics.len() <= MAX_CACHED_LYRIC_BYTES;
    let body = lyric_json(lyric);
    let updated = etag.filter(|_| cacheable).map(|etag| CachedLookup {
        url: url.clone(),
        etag,
        body: Arc::new(body.clone()),
    });
    cache.replace(&url, updated);
    Ok(body)
}

async fn get<T: DeserializeOwned>(request: RequestBuilder) -> Result<T, String> {
    let response = request.send().await.map_err(|_| "NetworkError")?;
    decode_response(response).await
}

async fn decode_response<T: DeserializeOwned>(response: reqwest::Response) -> Result<T, String> {
    match response.status() {
        StatusCode::OK => {}
        StatusCode::NOT_FOUND => return Err("NotFound".into()),
        StatusCode::TOO_MANY_REQUESTS => return Err("RateLimited".into()),
        _ => return Err("HttpError".into()),
    }
    let body = response.json::<Response<T>>().await.map_err(|error| {
        if error.is_decode() {
            "ParseError"
        } else {
            "NetworkError"
        }
    })?;
    if !body.success {
        return Err("ParseError".into());
    }
    body.data.ok_or_else(|| "ParseError".into())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::test_http::{self, Server};

    const SEARCH_RESPONSE: &str = concat!(
        "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nConnection: close\r\n\r\n",
        r#"{"success":true,"data":[
            {"id":42,"videoId":"testVideoId","song":"Signal & Sky","artist":"Atlas","album":"Demo","duration":249},
            {"id":43,"videoId":"testVideoId","song":"Signal & Sky","artist":"Atlas","album":"Demo","duration":249}
        ]}"#
    );
    const LYRICS_RESPONSE: &str = concat!(
        "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nETag: W/\"version-1\"\r\nConnection: close\r\n\r\n",
        r#"{"success":true,"data":{"id":42,"videoId":"testVideoId","song":"Signal & Sky",
            "artist":"Atlas","album":"Demo","format":"lrc","lyrics":"[00:01.00]Hello",
            "submitter":{"keyId":"0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef","displayName":"Author"},
            "matchedBy":"song_artist"}}"#
    );

    fn call(server: &Server, operation: &str, id: &str) -> Result<Value, String> {
        call_with_cache(server, operation, id, &LookupCache::default())
    }

    fn call_with_cache(
        server: &Server,
        operation: &str,
        id: &str,
        cache: &LookupCache,
    ) -> Result<Value, String> {
        let request = serde_json::from_value(json!({
            "provider": "unison",
            "operation": operation,
            "track": {
                "id": id,
                "title": "Signal & Sky",
                "artist": "Atlas",
                "album": "Demo",
                "duration_ms": 248_800
            }
        }))
        .unwrap();
        tokio::runtime::Builder::new_current_thread()
            .enable_all()
            .build()
            .unwrap()
            .block_on(request_with(
                &test_http::client(),
                &server.url,
                &request,
                cache,
            ))
    }

    fn received_url(server: &Server) -> reqwest::Url {
        let requests = server.requests();
        let target = requests[0].split_whitespace().nth(1).unwrap();
        reqwest::Url::parse(&format!("{}{target}", server.url)).unwrap()
    }

    #[test]
    fn search_keeps_distinct_lyric_versions_and_converts_track_duration() {
        let server = Server::new(vec![SEARCH_RESPONSE]);
        let result = call(&server, "search", "").unwrap();
        let url = received_url(&server);
        let query: std::collections::HashMap<_, _> = url.query_pairs().collect();
        assert_eq!(url.path(), "/lyrics/search");
        assert_eq!(query["q"], "Signal & Sky Atlas");
        assert_eq!(query["limit"], "50");
        let candidates = result["candidates"].as_array().unwrap();
        assert_eq!(candidates.len(), 2);
        assert_eq!(candidates[0]["id"], "42");
        assert_eq!(candidates[1]["id"], "43");
        assert_eq!(candidates[0]["duration_ms"], 249_000);
        server.finish();
    }

    #[test]
    fn fetch_loads_the_selected_version_and_preserves_submission_identity() {
        let server = Server::new(vec![LYRICS_RESPONSE]);
        let result = call(&server, "fetch", "42").unwrap();
        assert_eq!(received_url(&server).path(), "/lyrics/42");
        assert_eq!(result["track"]["id"], "42");
        assert_eq!(result["video_id"], "testVideoId");
        assert_eq!(result["submitter"]["displayName"], "Author");
        assert_eq!(result["format"], "lrc");
        assert_eq!(result["lyrics"], "[00:01.00]Hello");
        server.finish();

        let wrong_version = Server::new(vec![LYRICS_RESPONSE]);
        assert_eq!(
            call(&wrong_version, "fetch", "43"),
            Err("ParseError".into())
        );
        wrong_version.finish();
    }

    #[test]
    fn lookup_sends_recording_metadata_without_inventing_response_duration() {
        let server = Server::new(vec![LYRICS_RESPONSE]);
        let result = call(&server, "lookup", "").unwrap();
        let url = received_url(&server);
        let query: std::collections::HashMap<_, _> = url.query_pairs().collect();
        assert_eq!(url.path(), "/lyrics");
        assert_eq!(query["song"], "Signal & Sky");
        assert_eq!(query["artist"], "Atlas");
        assert_eq!(query["album"], "Demo");
        assert_eq!(query["duration"], "249");
        assert_eq!(result["track"]["duration_ms"], 0);
        assert_eq!(result["matched_by"], "song_artist");
        server.finish();
    }

    #[test]
    fn lookup_uses_the_saved_etag_and_discards_invalidated_lyrics() {
        let server = Server::new(vec![
            LYRICS_RESPONSE,
            "HTTP/1.1 304 Not Modified\r\nConnection: close\r\n\r\n",
            "HTTP/1.1 429 Too Many Requests\r\nContent-Length: 0\r\nConnection: close\r\n\r\n",
            "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n",
            LYRICS_RESPONSE,
        ]);
        let cache = LookupCache::default();
        let lookup = || call_with_cache(&server, "lookup", "", &cache);
        let original = lookup().unwrap();
        assert_eq!(lookup().unwrap(), original);
        assert_eq!(lookup(), Err("RateLimited".into()));
        assert_eq!(lookup(), Err("NotFound".into()));
        assert_eq!(lookup().unwrap(), original);

        let requests = server.request_headers();
        assert!(!requests[0].to_ascii_lowercase().contains("if-none-match:"));
        for request in &requests[1..4] {
            assert!(request
                .to_ascii_lowercase()
                .contains("if-none-match: w/\"version-1\"\r\n"));
        }
        assert!(!requests[4].to_ascii_lowercase().contains("if-none-match:"));
        server.finish();
    }

    #[test]
    fn lookup_distinguishes_missing_lyrics_from_rate_limit_and_invalid_payload() {
        for (response, error) in [
            (
                "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n",
                "NotFound",
            ),
            (
                "HTTP/1.1 429 Too Many Requests\r\nContent-Length: 0\r\n\r\n",
                "RateLimited",
            ),
            (
                "HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n{\"success\":true}",
                "ParseError",
            ),
        ] {
            let server = Server::new(vec![response]);
            assert_eq!(call(&server, "lookup", ""), Err(error.into()));
            server.finish();
        }
    }
}
