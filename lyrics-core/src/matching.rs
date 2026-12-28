use crate::lrc;
use std::collections::{HashMap, HashSet};
use unicode_normalization::UnicodeNormalization;

pub(crate) const EARLY_ACCEPT_SCORE: f64 = 0.70;
pub(crate) const MIN_TITLE_SIMILARITY: f64 = 0.55;
const EARLY_ACCEPT_TITLE_SIMILARITY: f64 = 0.80;
const EARLY_ACCEPT_MIN_ARTIST_SIMILARITY: f64 = 0.35;

const TITLE_WEIGHT: f64 = 0.54;
const ARTIST_WEIGHT: f64 = 0.30;
const DURATION_WEIGHT: f64 = 0.13;
const ALBUM_WEIGHT: f64 = 0.03;
const VERSION_GROUP_PENALTY: f64 = 0.04;
const MAX_VERSION_PENALTY: f64 = 0.12;

const VERSION_MARKER_GROUPS: &[&[&str]] = &[
    &[
        "live",
        "concert",
        "现场",
        "現場",
        "现场版",
        "現場版",
        "라이브",
        "ライブ",
        "ライブ版",
        "ライブバージョン",
        "ライヴ",
        "ライヴ版",
    ],
    &[
        "remix",
        "remixed",
        "rework",
        "original mix",
        "club mix",
        "混音",
        "混音版",
        "dj版",
        "リミックス",
        "リミックス版",
        "リミックスバージョン",
    ],
    &[
        "acoustic",
        "unplugged",
        "不插电",
        "不插電",
        "アコースティック",
        "アコースティック版",
        "アコースティックバージョン",
    ],
    &[
        "instrumental",
        "karaoke",
        "伴奏",
        "纯音乐",
        "純音樂",
        "インスト",
        "インスト版",
        "インストゥルメンタル",
        "インストゥルメンタル版",
        "インストゥルメンタルバージョン",
        "カラオケ",
    ],
    &[
        "sped up",
        "speed up",
        "nightcore",
        "加速",
        "加速版",
        "スピードアップ",
        "高速版",
    ],
    &[
        "slowed",
        "slowed down",
        "慢速",
        "慢速版",
        "减速",
        "減速",
        "减速版",
        "減速版",
        "スロー",
        "スロー版",
        "スローバージョン",
    ],
    &[
        "remaster",
        "remastered",
        "re mastered",
        "重制",
        "重製",
        "重制版",
        "重製版",
        "リマスター",
        "リマスター版",
        "リマスターバージョン",
        "リマスタリング",
    ],
    &[
        "radio edit",
        "single edit",
        "edit",
        "剪辑版",
        "剪輯版",
        "ラジオエディット",
        "シングルエディット",
        "エディット",
    ],
    &["demo", "demo version", "小样", "小樣", "デモ", "デモ版"],
    &[
        "cover",
        "cover version",
        "翻唱",
        "翻唱版",
        "カバー",
        "カバー版",
    ],
    &[
        "extended",
        "extended version",
        "加长版",
        "加長版",
        "拡張版",
        "ロングバージョン",
    ],
    &[
        "album version",
        "single version",
        "alternate version",
        "original version",
        "taylor s version",
        "deluxe edition",
        "特别版",
        "特別版",
        "アルバムバージョン",
        "シングルバージョン",
        "別バージョン",
        "オリジナルバージョン",
    ],
    &[
        "mono",
        "stereo",
        "mono mix",
        "stereo mix",
        "单声道",
        "單聲道",
        "モノラル",
        "ステレオ",
    ],
];

fn match_text(text: &str) -> String {
    if text.is_ascii() {
        return text.to_owned();
    }
    static CHARACTERS: std::sync::OnceLock<HashMap<char, char>> = std::sync::OnceLock::new();
    let characters = CHARACTERS.get_or_init(|| {
        include_str!("../data/opencc/TSCharacters.txt")
            .lines()
            .filter(|line| !line.starts_with('#'))
            .filter_map(|line| {
                let (source, targets) = line.split_once('\t')?;
                let mut source = source.chars();
                let from = source.next()?;
                if source.next().is_some() {
                    return None;
                }
                let to = targets.split_whitespace().next()?.chars().next()?;
                Some((from, to))
            })
            .collect()
    });
    text.chars()
        .map(|c| characters.get(&c).copied().unwrap_or(c))
        .collect()
}

fn has_cjk(value: &str) -> bool {
    value
        .chars()
        .any(|c| matches!(c, '\u{3040}'..='\u{30ff}' | '\u{3400}'..='\u{9fff}'))
}

pub(crate) fn different_scripts(left: &str, right: &str) -> bool {
    has_cjk(left) != has_cjk(right)
        && left.chars().any(char::is_alphabetic)
        && right.chars().any(char::is_alphabetic)
}

#[derive(Clone, Copy, Debug)]
pub(crate) struct MatchMetadata<'a> {
    pub(crate) title: &'a str,
    pub(crate) artist: &'a str,
    pub(crate) album: &'a str,
    pub(crate) duration_ms: Option<u64>,
}

#[derive(Clone, Copy, Debug)]
pub(crate) struct MatchScore {
    pub(crate) total: f64,
    pub(crate) title_similarity: f64,
    pub(crate) artist_similarity: Option<f64>,
    pub(crate) album_similarity: Option<f64>,
    pub(crate) duration_similarity: Option<f64>,
    pub(crate) version_penalty: f64,
}

#[derive(Clone, Debug, Eq, PartialEq)]
pub(crate) struct SearchQuery {
    pub(crate) title: String,
    pub(crate) artist: Option<String>,
}

fn title_variants(title: &str) -> Vec<String> {
    let original = clean_query_part(title);
    let mut variants = vec![original.clone(), simplify_title(&original)];
    for (open, close) in [('(', ')'), ('（', '）'), ('[', ']'), ('【', '】')] {
        if let Some(without_close) = original.strip_suffix(close) {
            if let Some((base, annotation)) = without_close.rsplit_once(open) {
                let base = base.trim();
                let annotation = annotation.trim();
                let has_kana = |s: &str| s.chars().any(|c| matches!(c, '\u{3040}'..='\u{30ff}'));
                if !base.is_empty()
                    && !annotation.is_empty()
                    && (different_scripts(base, annotation)
                        || has_kana(base) != has_kana(annotation))
                    && version_difference_penalty(&original, base) == 0.0
                {
                    variants.push(base.to_owned());
                }
            }
        }
    }
    for index in 0..variants.len() {
        let localized = match_text(&variants[index]);
        if localized != variants[index] {
            variants.push(localized);
        }
    }
    let mut seen = HashSet::new();
    variants
        .into_iter()
        .filter(|s| !s.is_empty() && seen.insert(s.to_lowercase()))
        .collect()
}

/// Shared structured plan: title variants with artist, followed by title-only fallback.
/// Version markers stay in the original metadata used for scoring, even when a broader
/// search omits them. API adapters must not invent their own title variants.
pub(crate) fn build_search_queries(title: &str, artist: &str) -> Vec<SearchQuery> {
    let mut queries = Vec::new();
    let mut seen = HashSet::new();
    for (alias_title, alias_artist) in crate::aliases::search_queries(title, artist) {
        push_unique_query(
            &mut queries,
            &mut seen,
            &alias_title,
            alias_artist.as_deref(),
        );
    }
    let titles = title_variants(title);
    let artist = non_empty(clean_query_part(artist));
    if let Some(localized) = artist.as_deref().and_then(crate::aliases::localized_artist) {
        for title in &titles {
            push_unique_query(&mut queries, &mut seen, title, Some(&localized));
        }
    }
    if let Some(artist) = artist.as_deref() {
        for title in &titles {
            push_unique_query(&mut queries, &mut seen, title, Some(artist));
        }
    }
    for title in &titles {
        push_unique_query(&mut queries, &mut seen, title, None);
    }
    queries
}

/// Free-text projection of the same plan (NetEase and Spotify). Structured APIs use
/// build_search_queries because their search endpoints do not accept an album field.
/// Keep NetEase's five-round budget, reserving the broadest fallback when truncated.
pub(crate) fn build_search_keywords(title: &str, artist: &str, album: &str) -> Vec<String> {
    let title = clean_query_part(title);
    let artist = clean_query_part(artist);
    let album = clean_query_part(album);
    let mut keywords = crate::aliases::search_keywords(&title, &artist);
    if !title.is_empty() && !artist.is_empty() && !album.is_empty() {
        keywords.push(format!("{title} {album} {artist}"));
    }
    keywords.extend(build_search_queries(&title, &artist).into_iter().map(
        |query| match query.artist {
            Some(artist) => format!("{} {artist}", query.title),
            None => query.title,
        },
    ));
    let mut seen = HashSet::new();
    keywords.retain(|keyword| seen.insert(keyword.to_lowercase()));
    if keywords.len() > 5 {
        let broadest = keywords.pop().unwrap();
        keywords.truncate(4);
        keywords.push(broadest);
    }
    keywords
}

pub(crate) fn score_candidate(
    query: MatchMetadata<'_>,
    candidate: MatchMetadata<'_>,
) -> Option<MatchScore> {
    score_candidate_with_policy(query, candidate, false)
}

pub(crate) fn score_metadata_alias(
    query: MatchMetadata<'_>,
    candidate: MatchMetadata<'_>,
) -> MatchScore {
    score_candidate_with_policy(query, candidate, true)
        .expect("alias ranking accepts every candidate")
}

fn score_candidate_with_policy(
    query: MatchMetadata<'_>,
    candidate: MatchMetadata<'_>,
    relaxed: bool,
) -> Option<MatchScore> {
    let title_similarity = title_similarity(query.title, candidate.title);
    let mut artist_similarity = compare_artists(query.artist, candidate.artist);
    let close_duration = query
        .duration_ms
        .filter(|ms| *ms > 0)
        .zip(candidate.duration_ms.filter(|ms| *ms > 0))
        .is_some_and(|(left, right)| left.abs_diff(right) <= 2_000);
    let version_penalty = version_difference_penalty(query.title, candidate.title);
    let localized_title = title_similarity < MIN_TITLE_SIMILARITY
        && different_scripts(query.title, candidate.title)
        && artist_similarity.is_some_and(|score| score >= 0.85)
        && close_duration
        && version_penalty == 0.0;
    if !relaxed && title_similarity < MIN_TITLE_SIMILARITY && !localized_title {
        return None;
    }
    if title_similarity >= 0.95
        && close_duration
        && version_penalty == 0.0
        && different_scripts(query.artist, candidate.artist)
    {
        artist_similarity = artist_similarity.map(|score| score.max(0.80));
    }

    let album_similarity = compare_optional_text(query.album, candidate.album);
    let duration_similarity = compare_optional_duration(query.duration_ms, candidate.duration_ms);

    let title_confidence = if localized_title {
        0.80
    } else {
        title_similarity
    };
    let mut weighted_sum = title_confidence * TITLE_WEIGHT;
    let mut compared_weight = TITLE_WEIGHT;
    if let Some(value) = artist_similarity {
        weighted_sum += value * ARTIST_WEIGHT;
        compared_weight += ARTIST_WEIGHT;
    }
    if let Some(value) = duration_similarity {
        weighted_sum += value * DURATION_WEIGHT;
        compared_weight += DURATION_WEIGHT;
    }
    if let Some(value) = album_similarity {
        weighted_sum += value * ALBUM_WEIGHT;
        compared_weight += ALBUM_WEIGHT;
    }

    let total = (weighted_sum / compared_weight - version_penalty).clamp(0.0, 1.0);
    Some(MatchScore {
        total,
        title_similarity,
        artist_similarity,
        album_similarity,
        duration_similarity,
        version_penalty,
    })
}

/// A candidate may remain eligible for the final fallback without being strong enough to stop
/// broader searches. Missing metadata is neutral for ranking, but cannot inflate a weak title into
/// an early return; an explicit artist conflict also requires the remaining variants to run.
pub(crate) fn is_confident_early_match(score: &MatchScore) -> bool {
    score.total >= EARLY_ACCEPT_SCORE
        && score.title_similarity >= EARLY_ACCEPT_TITLE_SIMILARITY
        && !score
            .artist_similarity
            .is_some_and(|value| value < EARLY_ACCEPT_MIN_ARTIST_SIMILARITY)
}

pub(crate) fn normalize_usable_lrc(value: String) -> Option<String> {
    let value = if value.contains('\r') {
        value.replace("\r\n", "\n").replace('\r', "\n")
    } else {
        value
    };
    let usable = lrc::timed_lines(&value).any(|(_, text)| has_lyric_body(&text));
    usable.then_some(value)
}

fn has_lyric_body(text: &str) -> bool {
    let mut remaining = text.trim();
    while let Some(after_open) = remaining.strip_prefix('[') {
        let Some(end) = after_open.find(']') else {
            return true;
        };
        let tag = after_open[..end].trim().to_lowercase();
        let key = tag.split_once(':').map(|(key, _)| key.trim());
        if !matches!(
            key,
            Some(
                "ar" | "al"
                    | "ti"
                    | "au"
                    | "by"
                    | "re"
                    | "ve"
                    | "length"
                    | "offset"
                    | "tool"
                    | "id"
                    | "hash"
                    | "language"
            )
        ) {
            return true;
        }
        remaining = after_open[end + 1..].trim_start();
    }
    !remaining.is_empty()
}

pub(crate) fn simplify_title(value: &str) -> String {
    let mut title = clean_query_part(value);
    loop {
        if let Some((prefix, suffix)) = trailing_modifier(&title) {
            if is_known_modifier(suffix) {
                let simplified = clean_query_part(prefix);
                if !simplified.is_empty() && simplified != title {
                    title = simplified;
                    continue;
                }
            }
        }

        if let Some(index) = feature_suffix_start(&title) {
            let prefix = clean_query_part(&title[..index]);
            if !prefix.is_empty() && prefix != title {
                title = prefix;
                continue;
            }
        }

        break;
    }
    title
}

pub(crate) fn text_similarity(left: &str, right: &str) -> f64 {
    let left_identity = normalize_identity(left);
    if left == right {
        return if left_identity.is_empty() { 0.0 } else { 1.0 };
    }
    let right_identity = normalize_identity(right);
    if left_identity.is_empty() || right_identity.is_empty() {
        return 0.0;
    }
    if left_identity == right_identity {
        return 1.0;
    }

    let left_words = normalize_words(left);
    let right_words = normalize_words(right);
    let left_compact = compact(&left_words);
    let right_compact = compact(&right_words);

    if left_compact.is_empty() || right_compact.is_empty() {
        return 0.0;
    }
    if left_compact == right_compact {
        return 1.0;
    }

    let length_ratio = left_compact
        .chars()
        .count()
        .min(right_compact.chars().count()) as f64
        / left_compact
            .chars()
            .count()
            .max(right_compact.chars().count()) as f64;
    let token_overlap = token_dice_coefficient(&left_words, &right_words);
    let token_score = token_overlap * length_ratio;
    let left_token_count = left_words.split_whitespace().count();
    let right_token_count = right_words.split_whitespace().count();
    let mut char_score =
        dice_coefficient(&left_compact, &right_compact) * (0.5 + length_ratio * 0.5);

    if left_token_count > 1 || right_token_count > 1 {
        // Character bigrams alone overrate titles that merely share a short prefix. Exact token
        // overlap keeps reordered titles strong while damping "Song A" vs "Song B".
        char_score *= token_overlap.sqrt();
        if left_token_count != right_token_count
            && token_sequence_contains(&left_words, &right_words)
        {
            char_score = char_score.min(token_score);
        }
    }

    char_score.max(token_score)
}

pub(crate) fn title_similarity(query_title: &str, candidate_title: &str) -> f64 {
    let query_titles = title_variants(query_title);
    let candidate_titles =
        (query_title != candidate_title).then(|| title_variants(candidate_title));
    let candidate_titles = candidate_titles.as_ref().unwrap_or(&query_titles);
    query_titles
        .iter()
        .flat_map(|left| {
            candidate_titles
                .iter()
                .map(move |right| text_similarity(left, right))
        })
        .fold(0.0, f64::max)
}

fn compare_artists(left: &str, right: &str) -> Option<f64> {
    let full = compare_optional_text(left, right)?;
    if full == 1.0 {
        return Some(full);
    }
    let text_score = left
        .split([';', ',', '、', '，'])
        .flat_map(|left| {
            right
                .split([';', ',', '、', '，'])
                .map(move |right| text_similarity(left, right))
        })
        .fold(full, f64::max);
    if text_score == 1.0 {
        return Some(text_score);
    }
    // A catalogue-learned romanization of the same performer is a known identity, not a text
    // guess: "Jay Chou" and "周杰倫" are the same artist even though no character matches.
    // Compare through the same traditional→simplified normalization the scorer uses, so a
    // catalogue spelling (周杰倫) still matches the lyrics source's (周杰伦).
    let normalized_right = match_text(right);
    let normalized_left = match_text(left);
    let learned_alias = crate::aliases::localized_artist(left).is_some_and(|localized| {
        text_similarity(&match_text(&localized), &normalized_right) >= 0.90
    }) || crate::aliases::localized_artist(right).is_some_and(|localized| {
        text_similarity(&match_text(&localized), &normalized_left) >= 0.90
    });
    Some(if learned_alias {
        text_score.max(1.0)
    } else {
        text_score
    })
}

fn compare_optional_text(left: &str, right: &str) -> Option<f64> {
    let left = clean_query_part(left);
    let right = clean_query_part(right);
    if left.is_empty() || right.is_empty() {
        None
    } else {
        Some(text_similarity(&left, &right))
    }
}

fn compare_optional_duration(left: Option<u64>, right: Option<u64>) -> Option<f64> {
    let (left, right) = left
        .filter(|value| *value > 0)
        .zip(right.filter(|value| *value > 0))?;
    let difference = left.abs_diff(right);
    Some(match difference {
        0..=2_000 => 1.0,
        2_001..=5_000 => 0.85,
        5_001..=10_000 => 0.60,
        10_001..=15_000 => 0.35,
        _ => 0.0,
    })
}

pub(crate) fn version_difference_penalty(query_title: &str, candidate_title: &str) -> f64 {
    let query_groups = version_groups(query_title);
    let candidate_groups = version_groups(candidate_title);
    let differences = (query_groups ^ candidate_groups).count_ones() as f64;
    (differences * VERSION_GROUP_PENALTY).min(MAX_VERSION_PENALTY)
}

fn version_markers() -> &'static [Vec<String>] {
    static GROUPS: std::sync::OnceLock<Vec<Vec<String>>> = std::sync::OnceLock::new();
    GROUPS.get_or_init(|| {
        VERSION_MARKER_GROUPS
            .iter()
            .map(|group| {
                group
                    .iter()
                    .map(|marker| {
                        let marker = normalize_words(marker);
                        if marker.is_ascii() {
                            format!(" {marker} ")
                        } else {
                            marker
                        }
                    })
                    .collect()
            })
            .collect()
    })
}

fn version_groups(value: &str) -> u16 {
    let padded = format!(" {} ", normalize_words(value));
    version_markers()
        .iter()
        .enumerate()
        .fold(0_u16, |mask, (index, markers)| {
            if markers.iter().any(|marker| padded.contains(marker)) {
                mask | (1 << index)
            } else {
                mask
            }
        })
}

fn trailing_modifier(value: &str) -> Option<(&str, &str)> {
    for (open, close) in [('(', ')'), ('[', ']'), ('（', '）'), ('【', '】')] {
        if value.ends_with(close) {
            let Some(index) = value.rfind(open) else {
                continue;
            };
            let prefix = value[..index].trim_end();
            if !prefix.is_empty() {
                return Some((
                    prefix,
                    &value[index + open.len_utf8()..value.len() - close.len_utf8()],
                ));
            }
        }
    }

    [" - ", " – ", " — ", " | ", "-", "–", "—", "|"]
        .iter()
        .filter_map(|separator| value.rsplit_once(*separator))
        .max_by_key(|(prefix, _)| prefix.len())
}

fn is_known_modifier(value: &str) -> bool {
    const EXACT_NON_VERSION_MODIFIERS: &[&str] = &[
        "official video",
        "official audio",
        "official music video",
        "official lyric video",
        "official lyrics video",
        "music video",
        "lyric video",
        "lyrics video",
        "lyrics",
        "audio",
        "video",
        "mv",
        "bonus track",
        "explicit",
        "clean",
        "完整版",
        "官方音频",
        "官方音頻",
        "歌词版",
        "歌詞版",
    ];

    let normalized = normalize_words(value);
    if normalized.is_empty() {
        return false;
    }

    is_feature_modifier(&normalized)
        || EXACT_NON_VERSION_MODIFIERS.contains(&normalized.as_str())
        || [
            "official video ",
            "official audio ",
            "official music video ",
            "official lyric video ",
            "official lyrics video ",
            "music video ",
            "lyric video ",
            "lyrics video ",
        ]
        .iter()
        .any(|prefix| normalized.starts_with(prefix))
        || is_clear_version_modifier(&normalized)
}

fn feature_suffix_start(value: &str) -> Option<usize> {
    let bytes = value.as_bytes();
    let mut earliest = None;
    for marker in [" feat.", " feat ", " ft.", " ft ", " featuring "] {
        let marker = marker.as_bytes();
        if marker.len() > bytes.len() {
            continue;
        }
        for index in 0..=bytes.len() - marker.len() {
            let end = index + marker.len();
            if value.is_char_boundary(index)
                && value.is_char_boundary(end)
                && bytes[index..end].eq_ignore_ascii_case(marker)
                && is_outside_brackets(value, index)
            {
                earliest = Some(earliest.map_or(index, |current: usize| current.min(index)));
            }
        }
    }
    earliest
}

fn is_feature_modifier(value: &str) -> bool {
    ["feat ", "featuring ", "ft "]
        .iter()
        .any(|prefix| value.starts_with(prefix))
}

fn is_clear_version_modifier(value: &str) -> bool {
    const EXACT: &[&str] = &[
        "live",
        "live version",
        "live recording",
        "live concert",
        "concert",
        "concert version",
        "concert live",
        "remix",
        "remixed",
        "rework",
        "acoustic",
        "acoustic version",
        "unplugged",
        "instrumental",
        "instrumental version",
        "karaoke",
        "sped up",
        "speed up",
        "nightcore",
        "slowed",
        "slowed down",
        "remaster",
        "remastered",
        "radio edit",
        "single edit",
        "edit",
        "demo",
        "cover",
        "cover version",
        "extended",
        "extended version",
        "original mix",
        "album version",
        "single version",
        "alternate version",
        "original version",
        "deluxe edition",
        "mono",
        "stereo",
        "from the vault",
        "现场版",
        "現場版",
        "ライブ",
        "라이브",
    ];
    const UNIQUE_MARKERS: &[&str] = &[
        "remaster",
        "remastered",
        "re mastered",
        "现场版",
        "現場版",
        "混音版",
        "不插电",
        "不插電",
        "伴奏",
        "纯音乐",
        "純音樂",
        "加速版",
        "慢速版",
        "减速版",
        "減速版",
        "重制版",
        "重製版",
        "翻唱版",
        "dj版",
    ];

    exact_version_marker(value)
        || EXACT.contains(&value)
        || [
            "live at ",
            "live from ",
            "live in ",
            "live on ",
            "recorded live ",
            "remix ",
            "remixed ",
            "rework ",
            "cover by ",
        ]
        .iter()
        .any(|prefix| value.starts_with(prefix))
        || [
            " remix", " rework", " mix", " edit", " version", " edition", " demo", " cover",
        ]
        .iter()
        .any(|suffix| value.ends_with(suffix))
        || UNIQUE_MARKERS.iter().any(|marker| value.contains(marker))
}

fn exact_version_marker(value: &str) -> bool {
    version_markers()
        .iter()
        .flatten()
        .any(|marker| marker.trim() == value)
}

fn is_outside_brackets(value: &str, byte_index: usize) -> bool {
    let mut depth = 0_u32;
    for ch in value[..byte_index].chars() {
        match ch {
            '(' | '[' | '（' | '【' => depth += 1,
            ')' | ']' | '）' | '】' => depth = depth.saturating_sub(1),
            _ => {}
        }
    }
    depth == 0
}

fn push_unique_query(
    queries: &mut Vec<SearchQuery>,
    seen: &mut HashSet<String>,
    title: &str,
    artist: Option<&str>,
) {
    let key = format!(
        "{}\0{}",
        clean_query_part(title).to_lowercase(),
        artist
            .map(|s| clean_query_part(s).to_lowercase())
            .unwrap_or_default()
    );
    if seen.insert(key) {
        queries.push(SearchQuery {
            title: title.to_string(),
            artist: artist.map(ToString::to_string),
        });
    }
}

fn clean_query_part(value: &str) -> String {
    value
        .nfkc()
        .collect::<String>()
        .replace(['\n', '\r', '\t'], " ")
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
}

fn normalize_words(value: &str) -> String {
    match_text(value)
        .nfkc()
        .collect::<String>()
        .to_lowercase()
        .chars()
        .map(|ch| {
            if ch.is_alphanumeric() || ch.is_whitespace() {
                ch
            } else {
                ' '
            }
        })
        .collect::<String>()
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
}

fn normalize_identity(value: &str) -> String {
    match_text(value)
        .nfkc()
        .collect::<String>()
        .to_lowercase()
        .replace(['\n', '\r', '\t'], " ")
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
}

fn compact(value: &str) -> String {
    value.chars().filter(|ch| !ch.is_whitespace()).collect()
}

fn token_dice_coefficient(left: &str, right: &str) -> f64 {
    let left_tokens = left.split_whitespace().collect::<Vec<_>>();
    let right_tokens = right.split_whitespace().collect::<Vec<_>>();
    if left_tokens.is_empty() || right_tokens.is_empty() {
        return 0.0;
    }

    let mut right_counts = HashMap::<&str, usize>::new();
    for token in &right_tokens {
        *right_counts.entry(token).or_default() += 1;
    }
    let mut intersection = 0_usize;
    for token in &left_tokens {
        if let Some(count) = right_counts.get_mut(token) {
            if *count > 0 {
                *count -= 1;
                intersection += 1;
            }
        }
    }

    (2.0 * intersection as f64) / (left_tokens.len() + right_tokens.len()) as f64
}

fn token_sequence_contains(left: &str, right: &str) -> bool {
    let left = format!(" {left} ");
    let right = format!(" {right} ");
    left.contains(&right) || right.contains(&left)
}

fn dice_coefficient(left: &str, right: &str) -> f64 {
    let left = left.chars().collect::<Vec<_>>();
    let right = right.chars().collect::<Vec<_>>();
    if left.len() < 2 || right.len() < 2 {
        return 0.0;
    }

    let left_pairs = left.windows(2).map(|pair| (pair[0], pair[1]));
    let mut right_pairs = right
        .windows(2)
        .map(|pair| (pair[0], pair[1]))
        .collect::<Vec<_>>();
    let mut intersection = 0;
    for pair in left_pairs {
        if let Some(index) = right_pairs.iter().position(|candidate| *candidate == pair) {
            intersection += 1;
            right_pairs.remove(index);
        }
    }

    (2.0 * intersection as f64) / (left.len() + right.len() - 2) as f64
}

fn non_empty(value: String) -> Option<String> {
    (!value.is_empty()).then_some(value)
}

#[cfg(test)]
mod artist_alias_tests {
    use super::*;

    #[test]
    fn a_learned_localized_artist_counts_as_the_same_performer() {
        crate::aliases::clear_artist_aliases();
        assert_eq!(compare_artists("Jay Chou", "周杰倫"), Some(0.0));

        crate::aliases::register_artist_alias("Jay Chou", "周杰倫");
        assert_eq!(compare_artists("Jay Chou", "周杰倫"), Some(1.0));
        assert_eq!(compare_artists("Jay Chou", "周杰伦"), Some(1.0));

        assert_eq!(compare_artists("Jay Chou", "李鑫ya"), Some(0.0));
        crate::aliases::clear_artist_aliases();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn metadata<'a>(
        title: &'a str,
        artist: &'a str,
        album: &'a str,
        duration_ms: Option<u64>,
    ) -> MatchMetadata<'a> {
        MatchMetadata {
            title,
            artist,
            album,
            duration_ms,
        }
    }

    #[test]
    fn exact_matches_preserve_empty_fields_and_collaborator_scores() {
        assert_eq!(title_similarity("  ", "  "), 0.0);
        assert_eq!(title_similarity("光 (Live)", "光 (Live)"), 1.0);
        assert_eq!(compare_artists("  ", "  "), None);
        assert_eq!(compare_artists("Ａ、B", "A、B"), Some(1.0));
        assert_eq!(compare_artists("Artist、Guest", "Guest"), Some(1.0));
    }

    #[test]
    fn lrc_validation_preserves_the_entire_normalized_input() {
        for invalid in ["", "[x[00:01]]正文", "[00:01][ar:Artist]"] {
            assert!(normalize_usable_lrc(invalid.into()).is_none());
        }
        for raw in ["[00:01]A\r[00:02]B\r\n", "[00:01]A\n[00:02]B\n"] {
            assert_eq!(
                normalize_usable_lrc(raw.into()).as_deref(),
                Some("[00:01]A\n[00:02]B\n")
            );
        }
    }

    #[test]
    fn version_markers_keep_word_boundaries_and_exact_modifier_matching() {
        assert_eq!(version_groups("delivery"), 0);
        assert_eq!(version_groups("live"), version_groups("現場版"));
        assert_eq!(version_groups("original mix"), version_groups("remix"));
        assert_ne!(version_groups("原曲現場版"), 0);
        assert!(exact_version_marker("original mix"));
        assert!(!exact_version_marker("an original mix"));
        for (index, group) in VERSION_MARKER_GROUPS.iter().enumerate() {
            for marker in *group {
                assert_ne!(version_groups(marker) & (1 << index), 0, "{marker}");
            }
        }
    }

    #[test]
    fn search_queries_progressively_relax_and_deduplicate() {
        assert_eq!(
            build_search_queries("Song (Live)", "Artist"),
            vec![
                SearchQuery {
                    title: "Song (Live)".to_string(),
                    artist: Some("Artist".to_string()),
                },
                SearchQuery {
                    title: "Song".to_string(),
                    artist: Some("Artist".to_string()),
                },
                SearchQuery {
                    title: "Song (Live)".to_string(),
                    artist: None,
                },
                SearchQuery {
                    title: "Song".to_string(),
                    artist: None,
                },
            ]
        );
        assert_eq!(
            build_search_queries("Song", "  "),
            vec![SearchQuery {
                title: "Song".to_string(),
                artist: None,
            }]
        );
    }

    #[test]
    fn title_simplification_only_removes_known_trailing_modifiers() {
        assert_eq!(simplify_title("Song (2011 Remastered)"), "Song");
        assert_eq!(simplify_title("Song - Live at Wembley"), "Song");
        assert_eq!(simplify_title("Song (Remix by Guest)"), "Song");
        assert_eq!(simplify_title("Song (Official Music Video)"), "Song");
        assert_eq!(simplify_title("Song feat. Guest"), "Song");
        assert_eq!(simplify_title("Song feat.Guest (Live)"), "Song");
        assert_eq!(simplify_title("İ feat. Guest"), "İ");
        assert_eq!(simplify_title("Song (Chapter Two)"), "Song (Chapter Two)");
        assert_eq!(simplify_title("Song (Video Games)"), "Song (Video Games)");
        assert_eq!(
            simplify_title("Song (With or Without You)"),
            "Song (With or Without You)"
        );
        assert_eq!(simplify_title("Song (Live Forever)"), "Song (Live Forever)");
        assert_eq!(
            simplify_title("(I Can't Get No) Satisfaction"),
            "(I Can't Get No) Satisfaction"
        );
        assert_eq!(simplify_title("花火（リミックス）"), "花火");
        assert_eq!(simplify_title("花火-アコースティック版"), "花火");
        assert_eq!(simplify_title("花火（リマスター版）"), "花火");
        assert_eq!(simplify_title("花火 - ライブバージョン"), "花火");
        assert_eq!(simplify_title("花火（物語）"), "花火(物語)");
        assert_eq!(
            simplify_title("花火（バージョン情報）"),
            "花火(バージョン情報)"
        );
    }

    #[test]
    fn compatibility_normalization_handles_full_width_and_symbol_titles() {
        assert_eq!(text_similarity("Ｓｏｎｇ", "Song"), 1.0);
        assert_eq!(text_similarity("ＡＢＣ（Live）", "ABC (Live)"), 1.0);
        assert_eq!(text_similarity("♡", "♡"), 1.0);
        assert_eq!(text_similarity("♡", "☆"), 0.0);
        assert_eq!(text_similarity("后来的我们", "後來的我們"), 1.0);
    }

    #[test]
    fn similarity_does_not_promote_short_prefixes_or_repeated_words() {
        for (query, candidate) in [
            ("A", "A Thousand Years"),
            ("Love", "Love Story"),
            ("La La La", "La"),
            ("Song A", "Song B"),
        ] {
            assert!(
                text_similarity(query, candidate) < MIN_TITLE_SIMILARITY,
                "{query:?} should not match {candidate:?}"
            );
        }

        assert!(text_similarity("Blue Moon Rising", "Rising Blue Moon") >= MIN_TITLE_SIMILARITY);
    }

    #[test]
    fn missing_artist_is_not_treated_as_an_explicit_mismatch() {
        let missing = score_candidate(
            metadata("Song", "", "", None),
            metadata("Song", "Candidate Artist", "", None),
        )
        .expect("related title");
        let mismatch = score_candidate(
            metadata("Song", "Query Artist", "", None),
            metadata("Song", "Different Performer", "", None),
        )
        .expect("related title");

        assert_eq!(missing.artist_similarity, None);
        assert_eq!(missing.total, 1.0);
        assert!(mismatch.artist_similarity.is_some_and(|score| score < 0.1));
        assert!(mismatch.total < EARLY_ACCEPT_SCORE);
    }

    #[test]
    fn early_accept_requires_strong_title_evidence_without_artist_conflict() {
        let weak_title = score_candidate(
            metadata("后来", "歌手", "", None),
            metadata("后来呢", "歌手", "", None),
        )
        .expect("minimum-related title");
        assert!(weak_title.total >= EARLY_ACCEPT_SCORE);
        assert!(!is_confident_early_match(&weak_title));

        let missing_artist = score_candidate(
            metadata("Ｓｏｎｇ", "Artist", "", None),
            metadata("Song", "", "", None),
        )
        .expect("compatibility-equivalent title");
        assert!(is_confident_early_match(&missing_artist));

        let conflicting_artist = score_candidate(
            metadata("Song", "Query Artist", "Album", Some(180_000)),
            metadata("Song", "Different Performer", "Album", Some(180_000)),
        )
        .expect("title-related candidate");
        assert!(conflicting_artist.total >= EARLY_ACCEPT_SCORE);
        assert!(!is_confident_early_match(&conflicting_artist));
    }

    #[test]
    fn low_total_related_title_remains_eligible_for_final_fallback() {
        let score = score_candidate(
            metadata("Song", "Query Artist", "Query Album", Some(180_000)),
            metadata("Song", "Different Performer", "Other Album", Some(260_000)),
        )
        .expect("title still meets the minimum relation");

        assert!(score.total < EARLY_ACCEPT_SCORE);
        assert_eq!(score.duration_similarity, Some(0.0));
    }

    #[test]
    fn version_difference_is_light_and_compared_symmetrically() {
        let same_version = score_candidate(
            metadata("Song (Live)", "Artist", "", Some(180_000)),
            metadata("Song - Concert", "Artist", "", Some(180_000)),
        )
        .expect("synonymous live version");
        let repeated_synonyms = score_candidate(
            metadata("Song (Live)", "Artist", "", Some(180_000)),
            metadata("Song - Live Concert", "Artist", "", Some(180_000)),
        )
        .expect("same version group");
        let different_version = score_candidate(
            metadata("Song", "Artist", "", Some(180_000)),
            metadata("Song - Live", "Artist", "", Some(180_000)),
        )
        .expect("related version");

        assert_eq!(same_version.version_penalty, 0.0);
        assert_eq!(repeated_synonyms.version_penalty, 0.0);
        assert_eq!(different_version.version_penalty, VERSION_GROUP_PENALTY);
        assert!(different_version.total >= EARLY_ACCEPT_SCORE);

        assert_eq!(
            version_difference_penalty("Live Forever", "Live Forever (2011 Remastered)"),
            VERSION_GROUP_PENALTY
        );
    }

    #[test]
    fn distant_duration_only_loses_its_component() {
        let score = score_candidate(
            metadata("Song", "Artist", "", Some(180_000)),
            metadata("Song", "Artist", "", Some(300_000)),
        )
        .expect("related title");

        assert_eq!(score.duration_similarity, Some(0.0));
        assert!(score.total >= EARLY_ACCEPT_SCORE);
    }

    #[test]
    fn clearly_different_title_is_rejected() {
        assert!(score_candidate(
            metadata("Blue Moon", "Artist", "", None),
            metadata("Completely Unrelated", "Artist", "", None),
        )
        .is_none());
    }

    #[test]
    fn usable_lrc_requires_timestamp_and_non_empty_body() {
        assert!(normalize_usable_lrc("plain text only".to_string()).is_none());
        assert!(normalize_usable_lrc("[ar:Artist]\n[00:01.00]".to_string()).is_none());
        assert!(normalize_usable_lrc("[00:01.00][ar:Artist]".to_string()).is_none());
        assert_eq!(
            normalize_usable_lrc("[00:01.00]Line\r\n".to_string()).as_deref(),
            Some("[00:01.00]Line\n")
        );
    }
    #[test]
    fn localized_titles_require_independent_evidence_and_remain_final_fallbacks() {
        let query = metadata("マイライフ", "CY8ER", "", Some(198619));
        let found = score_candidate(query, metadata("MyLife", "CY8ER", "", Some(198666))).unwrap();
        assert!(!is_confident_early_match(&found));
        for candidate in [
            metadata("MyLife", "Other", "", Some(198666)),
            metadata("MyLife", "CY8ER", "", Some(230000)),
            metadata("MyLife", "CY8ER", "", None),
            metadata("MyLife - Live", "CY8ER", "", Some(198666)),
        ] {
            assert!(score_candidate(query, candidate).is_none());
        }
        assert!(score_candidate(
            metadata("マイライフ", "", "", Some(198619)),
            metadata("MyLife", "CY8ER", "", Some(198666))
        )
        .is_none());
    }

    #[test]
    fn localized_artists_are_supported_by_title_and_duration_not_assumed_equivalent() {
        let query = metadata("红豆", "王菲", "", Some(256000));
        let found =
            score_candidate(query, metadata("紅豆", "Faye Wong", "", Some(256026))).unwrap();
        assert!(is_confident_early_match(&found));
        for candidate in [
            metadata("紅豆", "Faye Wong", "", None),
            metadata("紅豆", "Faye Wong", "", Some(220000)),
        ] {
            assert!(!is_confident_early_match(
                &score_candidate(query, candidate).unwrap()
            ));
        }
        assert_eq!(text_similarity("周杰倫", "周杰伦"), 1.0);
        assert_eq!(match_text("夜に駆ける"), "夜に駆ける");
    }

    #[test]
    fn collaborative_artists_and_translated_annotations_share_the_same_policy() {
        let query = metadata("未だ、青い (湛蓝依旧)", "湊あくあ", "", Some(221121));
        let candidate = metadata("未だ、青い", "湊あくあ", "", Some(221189));
        assert!(is_confident_early_match(
            &score_candidate(query, candidate).unwrap()
        ));
        let score = score_candidate(
            metadata(
                "サンダーソニア",
                "PIKASONIC; iMeiden; 小花依ある",
                "",
                Some(171638),
            ),
            metadata("Sandersonia", "PIKASONIC", "", Some(171679)),
        )
        .unwrap();
        assert_eq!(score.artist_similarity, Some(1.0));
    }

    #[test]
    fn query_spellings_are_preserved_and_broadest_fallback_survives_budget() {
        let queries = build_search_queries("紅豆（Red Bean）", "王菲");
        assert_eq!(queries.first().unwrap().title, "紅豆(Red Bean)");
        assert!(queries
            .iter()
            .any(|q| q.title == "红豆" && q.artist.is_none()));
        let keywords = build_search_keywords("紅豆（Red Bean）", "王菲", "唱遊");
        assert_eq!(keywords.len(), 5);
        assert_eq!(keywords.last().unwrap(), "红豆");
        assert!(build_search_keywords("  ", "Artist", "Album").is_empty());
        assert_eq!(
            build_search_keywords("Faded", "Alan Walker", ""),
            vec!["Faded Alan Walker", "Faded"]
        );
        assert!(!title_variants("Song (Live)")
            .iter()
            .any(|title| title == "Live"));
    }
}
