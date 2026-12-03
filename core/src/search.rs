//! Search on the phone: matching tag, album and month names as typed.

/// What a candidate is.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum Kind {
    Tag,
    Album,
    Month,
}

/// One thing that can be found: `key` identifies it to the app (a tag's name, an album's id, a month
/// "YYYY-MM"); `label` is what is shown and matched (for a month, the app passes the month's name as
/// shown, e.g. "October 2026"); `count` is how many items it holds.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct Candidate {
    pub kind: Kind,
    pub key: String,
    pub label: String,
    pub count: u64,
}

/// A match: the candidate, and where in `label` the query was found, in UTF-16 code units
/// (what Swift's NSRange and Kotlin's String indices count).
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct Match {
    pub candidate: Candidate,
    pub start: u32,
    pub length: u32,
}

/// What a query found, each kind in its own list, best first.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct Found {
    pub tags: Vec<Match>,
    pub albums: Vec<Match>,
    pub months: Vec<Match>,
    pub best_tag: Option<String>,
}

/// At most this many matches are given for each kind.
const LIMIT: usize = 20;

/// A match before it is ordered: its rank, its folded label (the order after the rank and count), and
/// the match itself.
struct Scored {
    rank: u8,
    folded: String,
    found: Match,
}

/// Lowercases `text` and drops diacritics; returns the folded characters and, for each, the index of
/// the character of `text` it came from.
fn fold(text: &str) -> (Vec<char>, Vec<usize>) {
    let mut folded = Vec::new();
    let mut origin = Vec::new();
    for (index, c) in text.chars().enumerate() {
        for lower in c.to_lowercase() {
            if ('\u{0300}'..='\u{036F}').contains(&lower) {
                continue;
            }
            folded.push(base_letter(lower));
            origin.push(index);
        }
    }
    (folded, origin)
}

/// The base letter of a lower-case Latin letter with a common diacritic; any other character is itself.
fn base_letter(c: char) -> char {
    match c {
        'à' | 'á' | 'â' | 'ã' | 'ä' | 'å' => 'a',
        'ç' => 'c',
        'è' | 'é' | 'ê' | 'ë' => 'e',
        'ì' | 'í' | 'î' | 'ï' => 'i',
        'ñ' => 'n',
        'ò' | 'ó' | 'ô' | 'õ' | 'ö' | 'ø' => 'o',
        'ù' | 'ú' | 'û' | 'ü' => 'u',
        'ý' | 'ÿ' => 'y',
        other => other,
    }
}

/// Matches one candidate against the folded query; `None` when the label does not contain it.
fn score(candidate: &Candidate, query: &[char]) -> Option<Scored> {
    if query.is_empty() {
        return None;
    }
    let (folded, origin) = fold(&candidate.label);
    if query.len() > folded.len() {
        return None;
    }
    let at = (0..=folded.len() - query.len()).find(|&i| folded[i..i + query.len()] == *query)?;
    let rank = if folded == query {
        0
    } else if at == 0 {
        1
    } else if matches!(folded[at - 1], ' ' | '-' | '_' | '/') {
        2
    } else {
        3
    };
    // The range runs from the original character of the first matched folded character to that of
    // the last one, so it is in the original label.
    let first = origin[at];
    let mut last = origin[at + query.len() - 1];
    let label: Vec<char> = candidate.label.chars().collect();
    // A decomposed accent (a combining mark after its letter) belongs to the letter's highlight.
    while label
        .get(last + 1)
        .is_some_and(|c| ('\u{0300}'..='\u{036F}').contains(c))
    {
        last += 1;
    }
    let start: usize = label[..first].iter().map(|c| c.len_utf16()).sum();
    let length: usize = label[first..=last].iter().map(|c| c.len_utf16()).sum();
    Some(Scored {
        rank,
        folded: folded.iter().collect(),
        found: Match {
            candidate: candidate.clone(),
            start: start as u32,
            length: length as u32,
        },
    })
}

/// Orders one kind's matches: exact, then starts with, then word start, then the rest; ties by the
/// larger count, then by the folded label. At most `LIMIT` are kept.
fn ranked(mut scored: Vec<Scored>) -> Vec<Match> {
    scored.sort_by(|a, b| {
        a.rank
            .cmp(&b.rank)
            .then(b.found.candidate.count.cmp(&a.found.candidate.count))
            .then_with(|| a.folded.cmp(&b.folded))
    });
    scored.into_iter().take(LIMIT).map(|s| s.found).collect()
}

/// What `query` finds among `candidates`. The query is trimmed; an empty query finds nothing.
#[uniffi::export]
pub fn search(query: String, candidates: Vec<Candidate>) -> Found {
    let (query, _) = fold(query.trim());
    let mut tags = Vec::new();
    let mut albums = Vec::new();
    let mut months = Vec::new();
    for candidate in candidates {
        if let Some(scored) = score(&candidate, &query) {
            match candidate.kind {
                Kind::Tag => tags.push(scored),
                Kind::Album => albums.push(scored),
                Kind::Month => months.push(scored),
            }
        }
    }
    let tags = ranked(tags);
    let best_tag = tags.first().map(|m| m.candidate.key.clone());
    Found {
        tags,
        albums: ranked(albums),
        months: ranked(months),
        best_tag,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn candidate(kind: Kind, key: &str, label: &str, count: u64) -> Candidate {
        Candidate {
            kind,
            key: key.into(),
            label: label.into(),
            count,
        }
    }

    #[test]
    fn a_query_matches_tag_album_and_month_names_regardless_of_case_and_keeps_each_kind_in_its_own_list()
     {
        let found = search(
            "OCT".into(),
            vec![
                candidate(Kind::Tag, "octopus", "Octopus", 2),
                candidate(Kind::Album, "a1", "Octavia trip", 5),
                candidate(Kind::Month, "2026-10", "October 2026", 3),
            ],
        );
        assert_eq!(found.tags.len(), 1);
        assert_eq!(found.tags[0].candidate.key, "octopus");
        assert_eq!(found.albums.len(), 1);
        assert_eq!(found.albums[0].candidate.key, "a1");
        assert_eq!(found.months.len(), 1);
        assert_eq!(found.months[0].candidate.key, "2026-10");
        assert_eq!(found.best_tag.as_deref(), Some("octopus"));
    }

    #[test]
    fn an_exact_name_comes_before_a_name_that_starts_with_the_query_which_comes_before_one_with_it_inside()
     {
        let found = search(
            "sea".into(),
            vec![
                candidate(Kind::Tag, "inside", "Oceansea", 100),
                candidate(Kind::Tag, "starts", "Seaside", 1),
                candidate(Kind::Tag, "exact", "Sea", 1),
                candidate(Kind::Tag, "word", "Pre sea", 1),
            ],
        );
        let keys: Vec<&str> = found
            .tags
            .iter()
            .map(|m| m.candidate.key.as_str())
            .collect();
        assert_eq!(keys, vec!["exact", "starts", "word", "inside"]);
    }

    #[test]
    fn ties_are_broken_by_the_larger_count_and_then_by_the_folded_label() {
        let found = search(
            "sea".into(),
            vec![
                candidate(Kind::Tag, "b", "Sea b", 2),
                candidate(Kind::Tag, "wall", "Sea wall", 5),
                candidate(Kind::Tag, "a", "Sea a", 2),
            ],
        );
        let keys: Vec<&str> = found
            .tags
            .iter()
            .map(|m| m.candidate.key.as_str())
            .collect();
        assert_eq!(keys, vec!["wall", "a", "b"]);
    }

    #[test]
    fn a_query_that_matches_no_name_finds_nothing_and_an_empty_or_blank_query_finds_nothing() {
        let names = || {
            vec![
                candidate(Kind::Tag, "t", "Beach", 1),
                candidate(Kind::Album, "a", "Holiday", 1),
                candidate(Kind::Month, "2026-10", "October 2026", 1),
            ]
        };
        let none = search("zebra".into(), names());
        assert!(none.tags.is_empty() && none.albums.is_empty() && none.months.is_empty());
        assert_eq!(none.best_tag, None);

        for query in ["", "   "] {
            let found = search(query.into(), names());
            assert!(found.tags.is_empty() && found.albums.is_empty() && found.months.is_empty());
            assert_eq!(found.best_tag, None);
        }
    }

    #[test]
    fn the_matched_range_is_in_utf16_units_of_the_original_label() {
        let found = search("sea".into(), vec![candidate(Kind::Tag, "c", "Café sea", 1)]);
        assert_eq!(found.tags[0].start, 5);
        assert_eq!(found.tags[0].length, 3);

        let found = search("sea".into(), vec![candidate(Kind::Tag, "e", "😀 sea", 1)]);
        assert_eq!(found.tags[0].start, 3);
        assert_eq!(found.tags[0].length, 3);
    }

    #[test]
    fn diacritics_are_ignored_and_the_range_covers_the_accented_letters_of_the_label() {
        let found = search("cafe".into(), vec![candidate(Kind::Tag, "c", "Café", 1)]);
        assert_eq!(found.tags.len(), 1);
        assert_eq!(found.tags[0].start, 0);
        assert_eq!(found.tags[0].length, 4);
    }

    #[test]
    fn a_decomposed_accent_is_inside_the_matched_range() {
        let found = search(
            "cafe".into(),
            vec![candidate(Kind::Tag, "c", "Cafe\u{301}", 1)],
        );
        assert_eq!(found.tags[0].start, 0);
        assert_eq!(found.tags[0].length, 5);
    }

    #[test]
    fn at_most_twenty_matches_of_one_kind_are_given() {
        let candidates = (0..25)
            .map(|i| candidate(Kind::Album, &format!("a{i}"), &format!("Sea {i:02}"), 1))
            .collect();
        let found = search("sea".into(), candidates);
        assert_eq!(found.albums.len(), 20);
    }

    #[test]
    fn the_best_tag_is_the_first_tag_match() {
        let found = search(
            "sea".into(),
            vec![
                candidate(Kind::Tag, "ocean", "Ocean sea", 9),
                candidate(Kind::Tag, "seabird", "Seabird", 1),
                candidate(Kind::Album, "album", "Seaside", 1),
            ],
        );
        assert_eq!(found.best_tag.as_deref(), Some("seabird"));
    }
}
