use std::collections::BTreeMap;

pub(crate) fn parse_lrc_by_timestamp(lrc: &str) -> BTreeMap<u64, String> {
    parse_lrc_entries(lrc).into_iter().collect()
}

pub(crate) fn parse_lrc_entries(lrc: &str) -> Vec<(u64, String)> {
    let mut entries = Vec::new();
    for (times, text) in timed_lines(lrc) {
        let mut times = times.into_iter();
        if let Some(last) = times.next_back() {
            entries.extend(times.map(|time| (time, text.clone())));
            entries.push((last, text));
        }
    }
    entries.sort_by_key(|(time, _)| *time);
    entries
}

pub(crate) fn timed_lines(lrc: &str) -> impl Iterator<Item = (Vec<u64>, String)> + '_ {
    lrc.lines().filter_map(|raw| {
        let times = extract_time_tags(raw);
        if times.is_empty() {
            return None;
        }
        let text = strip_time_tags(raw);
        let trimmed = text.trim();
        if trimmed.is_empty() {
            return None;
        }
        let text = if trimmed.len() == text.len() {
            text
        } else {
            trimmed.to_owned()
        };
        Some((times, text))
    })
}

pub(crate) fn format_lrc_time(time_ms: u64) -> String {
    let minutes = time_ms / 60_000;
    let seconds = (time_ms % 60_000) / 1_000;
    let millis = time_ms % 1_000;
    format!("{minutes:02}:{seconds:02}.{millis:03}",)
}

fn extract_time_tags(line: &str) -> Vec<u64> {
    let mut times = Vec::new();
    let bytes = line.as_bytes();
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'[' {
            let Some(end_rel) = line[i..].find(']') else {
                break;
            };
            let end = i + end_rel;
            if let Some(time) = parse_time_tag(&line[i + 1..end]) {
                times.push(time);
            }
            i = end + 1;
            continue;
        }
        i += 1;
    }
    times
}

fn strip_time_tags(line: &str) -> String {
    let mut output = String::new();
    let bytes = line.as_bytes();
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'[' {
            let Some(end_rel) = line[i..].find(']') else {
                output.push_str(&line[i..]);
                break;
            };
            let end = i + end_rel;
            if parse_time_tag(&line[i + 1..end]).is_some() {
                i = end + 1;
                continue;
            }
        }
        if let Some(ch) = line[i..].chars().next() {
            output.push(ch);
            i += ch.len_utf8();
        } else {
            break;
        }
    }
    output
}

fn parse_time_tag(value: &str) -> Option<u64> {
    let mut parts = value.split(':');
    let minutes = parts.next()?.parse::<u64>().ok()?;
    let seconds_part = parts.next()?;
    if parts.next().is_some() {
        return None;
    }

    let mut second_parts = seconds_part.split('.');
    let seconds = second_parts.next()?.parse::<u64>().ok()?;
    let fraction = second_parts.next().unwrap_or("0");
    if second_parts.next().is_some() || seconds >= 60 {
        return None;
    }

    let millis = match fraction.len() {
        0 => 0,
        1 => fraction.parse::<u64>().ok()? * 100,
        2 => fraction.parse::<u64>().ok()? * 10,
        _ => fraction
            .chars()
            .take(3)
            .collect::<String>()
            .parse::<u64>()
            .ok()?,
    };

    Some(minutes * 60_000 + seconds * 1_000 + millis)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn bilingual_merge_keeps_the_last_duplicate_and_each_shared_timestamp() {
        let original = "[00:01]old\n[00:02][00:01]A\n[00:03]B";
        let translated = "[00:01]old\n[00:01]甲\n[00:02]A";
        assert_eq!(
            crate::merge_lrc(Some(original), Some(translated)).as_deref(),
            Some("[00:01.000]A / 甲\n[00:02.000]A\n[00:03.000]B\n")
        );
    }

    #[test]
    fn malformed_outer_tag_hides_the_inner_timestamp_but_not_its_text_neighbors() {
        assert!(parse_lrc_entries("[x[00:01]]正文").is_empty());
        assert_eq!(
            parse_lrc_entries("[00:01][x[00:02]]正文\n[00:01]B"),
            vec![(1000, "[x]正文".into()), (1000, "B".into())]
        );
    }

    #[test]
    fn unfinished_tags_remain_literal_after_a_valid_timestamp() {
        let suffix = format!("歌词{}終", "[".repeat(4096));
        assert!(parse_lrc_entries(&suffix).is_empty());
        assert_eq!(
            parse_lrc_entries(&format!("[00:01.123]{suffix}")),
            vec![(1123, suffix)]
        );
    }

    #[test]
    fn parse_lrc_entries_supports_multiple_timestamps_and_sorts() {
        let entries = parse_lrc_entries("[00:02.50]second\n[00:01.00][00:03.00]shared");

        assert_eq!(
            entries,
            vec![
                (1_000, "shared".to_string()),
                (2_500, "second".to_string()),
                (3_000, "shared".to_string()),
            ]
        );
    }

    #[test]
    fn parse_lrc_entries_ignores_metadata_and_invalid_seconds() {
        let entries = parse_lrc_entries("[ar:Artist]\n[00:60.00]bad\n[01:00.00]good");

        assert_eq!(entries, vec![(60_000, "good".to_string())]);
    }

    #[test]
    fn parse_lrc_entries_supports_millisecond_fraction_widths() {
        let entries = parse_lrc_entries("[00:01.1]a\n[00:02.12]b\n[00:03.1234]c");

        assert_eq!(
            entries,
            vec![
                (1_100, "a".to_string()),
                (2_120, "b".to_string()),
                (3_123, "c".to_string()),
            ]
        );
    }

    #[test]
    fn format_lrc_time_uses_three_digit_milliseconds() {
        assert_eq!(format_lrc_time(62_345), "01:02.345");
    }

    #[test]
    fn parse_lrc_by_timestamp_keeps_latest_text_for_duplicate_timestamps() {
        let lines = parse_lrc_by_timestamp("[00:01.00]first\n[00:01.00]second");

        assert_eq!(lines.get(&1_000), Some(&"second".to_string()));
    }
}
