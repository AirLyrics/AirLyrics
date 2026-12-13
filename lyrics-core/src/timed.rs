use crate::lrc::format_lrc_time;
use serde::{Deserialize, Serialize};

#[derive(Clone, Debug, Deserialize)]
pub(crate) struct TimedWord {
    pub text: String,
    pub start_ms: u64,
    pub end_ms: Option<u64>,
}

#[derive(Clone, Debug, Serialize)]
pub(crate) struct TimedSegment {
    pub text: String,
    pub start_ms: u64,
    pub end_ms: u64,
}

#[derive(Clone, Debug, Serialize)]
pub(crate) struct TimedLine {
    pub text: String,
    pub start_ms: u64,
    pub end_ms: u64,
    pub segments: Vec<TimedSegment>,
}

impl TimedLine {
    pub fn new(text: String, start_ms: u64, end_ms: Option<u64>, words: Vec<TimedWord>) -> Self {
        let text = text.trim();
        let end_ms = end_ms.or_else(|| words.last()?.end_ms).unwrap_or(start_ms);
        let segments = segments_for_text(text, end_ms, &words).unwrap_or_default();
        let start_ms = segments
            .first()
            .map_or(start_ms, |first| start_ms.min(first.start_ms));
        Self {
            text: text.to_owned(),
            start_ms,
            end_ms,
            segments,
        }
    }
}

fn segments_for_text(
    mut remaining: &str,
    end_ms: u64,
    words: &[TimedWord],
) -> Option<Vec<TimedSegment>> {
    let mut segments = Vec::with_capacity(words.len());
    let mut previous_end = 0;
    let mut tokens = words
        .iter()
        .filter(|w| !w.text.trim().is_empty())
        .peekable();
    while let Some(word) = tokens.next() {
        let next = tokens.peek().map_or(end_ms, |next| next.start_ms);
        let end = word.end_ms.unwrap_or(next);
        if word.start_ms < previous_end || end <= word.start_ms || end > next || end > end_ms {
            return None;
        }
        let rest = remaining.strip_prefix(word.text.trim())?.trim_start();
        let text = &remaining[..remaining.len() - rest.len()];
        segments.push(TimedSegment {
            text: text.to_owned(),
            start_ms: word.start_ms,
            end_ms: end,
        });
        remaining = rest;
        previous_end = end;
    }
    remaining.is_empty().then_some(segments)
}

#[derive(Clone, Debug)]
pub(crate) struct TimedLyrics {
    pub lrc: String,
    pub word_by_word: Vec<TimedLine>,
}

impl TimedLyrics {
    pub fn from_lines(mut lines: Vec<TimedLine>) -> Option<Self> {
        lines.retain(|line| {
            !line.text.is_empty()
                && line.start_ms < i64::MAX as u64
                && line.end_ms <= i64::MAX as u64
        });
        if lines.is_empty() {
            return None;
        }
        lines.sort_by_key(|line| line.start_ms);
        let mut next_start = None;
        for line in lines.iter_mut().rev() {
            if line.end_ms <= line.start_ms {
                line.end_ms = next_start
                    .filter(|&time| time > line.start_ms)
                    .unwrap_or(line.start_ms + 1);
            }
            next_start = Some(line.start_ms);
        }
        let lrc = lines
            .iter()
            .map(|line| format!("[{}]{}", format_lrc_time(line.start_ms), line.text))
            .collect::<Vec<_>>()
            .join("\n");
        if lines.iter().all(|line| line.segments.is_empty()) {
            lines.clear();
        }
        Some(Self {
            lrc,
            word_by_word: lines,
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn word(text: &str, start_ms: u64) -> TimedWord {
        TimedWord {
            text: text.into(),
            start_ms,
            end_ms: None,
        }
    }

    #[test]
    fn preserves_early_onsets_spacing_and_overlapping_lines() {
        let timed = TimedLyrics::from_lines(vec![
            TimedLine::new("二".into(), 1600, Some(2500), vec![word("二", 1600)]),
            TimedLine::new(
                "Go  now".into(),
                1100,
                Some(2000),
                vec![word("Go ", 1000), word(" ", 1100), word("now", 1500)],
            ),
        ])
        .unwrap();
        assert_eq!(timed.lrc, "[00:01.000]Go  now\n[00:01.600]二");
        let first = &timed.word_by_word[0];
        assert_eq!(first.segments[0].text, "Go  ");
        assert_eq!(first.segments[0].end_ms, 1500);
        assert_eq!(first.segments[1].end_ms, 2000);
    }

    #[test]
    fn bad_time_or_lyric_mismatch_only_downgrades_the_affected_line() {
        let lines = vec![
            TimedLine::new(
                "ab".into(),
                10,
                Some(30),
                vec![word("a", 12), word("b", 31)],
            ),
            TimedLine::new("ab".into(), 40, Some(50), vec![word("b", 42)]),
            TimedLine::new("ab".into(), 60, None, vec![word("ab", 60)]),
        ];
        let plain = TimedLyrics::from_lines(lines.clone()).unwrap();
        assert!(plain.word_by_word.is_empty());
        let mut mixed = lines;
        mixed.push(TimedLine::new(
            "c".into(),
            80,
            Some(90),
            vec![word("c", 80)],
        ));
        let timed = TimedLyrics::from_lines(mixed).unwrap();
        assert_eq!(timed.word_by_word.len(), 4);
        assert_eq!(timed.word_by_word[2].end_ms, 80);
        assert_eq!(timed.word_by_word[3].segments.len(), 1);
    }
}
