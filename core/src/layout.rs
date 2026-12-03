//! Laying out a timeline: items grouped by the day they were taken, and justified rows.

use crate::library::TimelineItem;

/// One picture in a row: its index in the input, and where it goes.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Cell {
    pub index: u32,
    pub x: f64,
    pub width: f64,
}

/// One row: its height (rounded), whether it fills the width, and its cells left to right.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Row {
    pub height: f64,
    pub full: bool,
    pub cells: Vec<Cell>,
}

/// Items taken on one day, in the order given. `day` is "YYYY-MM-DD", or None for items with no
/// capture time.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct DayGroup {
    pub day: Option<String>,
    pub items: Vec<TimelineItem>,
}

/// The target row height for a content width, as on the web page: 120 below 600, 160 below 1100, else 200.
#[uniffi::export]
pub fn row_height_for(width: f64) -> f64 {
    if width < 600.0 {
        120.0
    } else if width < 1100.0 {
        160.0
    } else {
        200.0
    }
}

/// An aspect that is absent, not finite or not positive counts as 1; otherwise it is clamped to [0.25, 4].
fn aspect_of(aspect: Option<f64>) -> f64 {
    match aspect {
        Some(a) if a.is_finite() && a > 0.0 => a.clamp(0.25, 4.0),
        _ => 1.0,
    }
}

/// A row before its cells are placed: indexes, the row's height and whether it fills the width.
struct Piece {
    indexes: Vec<usize>,
    height: f64,
    full: bool,
}

fn rows_of(aspects: &[f64], width: f64, row_height: f64, gap: f64) -> Vec<Piece> {
    let mut rows = Vec::new();
    let mut current: Vec<usize> = Vec::new();
    let mut sum = 0.0;
    for (index, &aspect) in aspects.iter().enumerate() {
        if !current.is_empty() && aspect * row_height >= width {
            rows.push(Piece {
                indexes: std::mem::take(&mut current),
                height: row_height,
                full: false,
            });
            sum = 0.0;
        }
        current.push(index);
        sum += aspect;
        let gaps = gap * (current.len() - 1) as f64;
        if sum * row_height + gaps >= width {
            rows.push(Piece {
                indexes: std::mem::take(&mut current),
                height: (width - gaps) / sum,
                full: true,
            });
            sum = 0.0;
        }
    }
    if !current.is_empty() {
        rows.push(Piece {
            indexes: current,
            height: row_height,
            full: false,
        });
    }
    rows
}

fn cells_of(piece: &Piece, aspects: &[f64], gap: f64) -> Row {
    let mut x = 0.0;
    let cells = piece
        .indexes
        .iter()
        .map(|&index| {
            let span = aspects[index] * piece.height;
            let left = f64::round(x);
            let right = f64::round(x + span);
            x += span + gap;
            Cell {
                index: index as u32,
                x: left,
                width: right - left,
            }
        })
        .collect();
    Row {
        height: f64::round(piece.height),
        full: piece.full,
        cells,
    }
}

/// Justified rows of the given aspects (width ÷ height, None when not known), in order.
/// Empty input: empty output. `width` ≤ 0: empty output.
#[uniffi::export]
pub fn justify(aspects: Vec<Option<f64>>, width: f64, row_height: f64, gap: f64) -> Vec<Row> {
    if aspects.is_empty() || width.is_nan() || width <= 0.0 {
        return Vec::new();
    }
    let aspects: Vec<f64> = aspects.into_iter().map(aspect_of).collect();
    rows_of(&aspects, width, row_height, gap)
        .iter()
        .map(|piece| cells_of(piece, &aspects, gap))
        .collect()
}

fn day_of(item: &TimelineItem) -> Option<String> {
    item.captured
        .as_ref()
        .map(|captured| captured.chars().take(10).collect())
}

/// Consecutive items with the same day (the first 10 characters of `captured`) grouped, in the order
/// given (the server gives newest first). Items without `captured` form groups with `day: None`;
/// consecutive ones share a group. Never reorders.
#[uniffi::export]
pub fn group_by_day(items: Vec<TimelineItem>) -> Vec<DayGroup> {
    let mut groups: Vec<DayGroup> = Vec::new();
    for item in items {
        let day = day_of(&item);
        match groups.last_mut() {
            Some(last) if last.day == day => last.items.push(item),
            _ => groups.push(DayGroup {
                day,
                items: vec![item],
            }),
        }
    }
    groups
}

/// The day groups of several already-grouped runs joined: when the last group of `before` and the
/// first of `after` are the same day (a day split across two pages or two months' loads), they become
/// one group. Used when a later page arrives.
#[uniffi::export]
pub fn join_days(before: Vec<DayGroup>, after: Vec<DayGroup>) -> Vec<DayGroup> {
    let mut joined = before;
    for group in after {
        match joined.last_mut() {
            Some(last) if last.day == group.day => last.items.extend(group.items),
            _ => joined.push(group),
        }
    }
    joined
}

#[cfg(test)]
mod tests {
    use super::*;

    fn item(id: &str, captured: Option<&str>) -> TimelineItem {
        TimelineItem {
            id: id.to_string(),
            mime: "image/jpeg".to_string(),
            version: "v".to_string(),
            thumb: true,
            aspect: Some(1.0),
            captured: captured.map(str::to_string),
            name: None,
            duration_ms: None,
            live_video: false,
            favorite: false,
        }
    }

    fn some(values: &[f64]) -> Vec<Option<f64>> {
        values.iter().map(|v| Some(*v)).collect()
    }

    #[test]
    fn a_full_row_fills_the_width_exactly() {
        let rows = justify(some(&[1.5, 0.75, 0.75, 0.75]), 390.0, 120.0, 3.0);
        assert_eq!(rows.len(), 1);
        let row = &rows[0];
        assert!(row.full);
        assert_eq!(row.cells.len(), 4);
        let last = row.cells.last().unwrap();
        assert!((last.x + last.width - 390.0).abs() <= 1.0);
        assert_eq!(row.height, f64::round((390.0 - 9.0) / 3.75));
    }

    #[test]
    fn a_picture_wider_than_the_width_stands_alone() {
        let rows = justify(some(&[1.0, 4.0, 1.0]), 390.0, 120.0, 3.0);
        assert_eq!(rows.len(), 3);
        assert!(!rows[0].full);
        assert_eq!(rows[0].height, 120.0);
        assert_eq!(rows[0].cells.len(), 1);
        assert!(rows[1].full);
        assert_eq!(rows[1].cells.len(), 1);
        assert_eq!(rows[1].cells[0].index, 1);
        assert_eq!(rows[1].cells[0].x, 0.0);
        assert_eq!(rows[1].cells[0].width, 390.0);
    }

    #[test]
    fn the_last_row_of_a_run_keeps_the_target_height() {
        let rows = justify(some(&[1.0, 1.0, 1.0, 1.0, 1.0]), 390.0, 120.0, 3.0);
        let last = rows.last().unwrap();
        assert!(!last.full);
        assert_eq!(last.height, 120.0);
        assert_eq!(last.cells[0].width, 120.0);
    }

    #[test]
    fn an_unknown_zero_or_absurd_aspect_counts_as_one_or_is_clamped() {
        assert_eq!(aspect_of(None), 1.0);
        assert_eq!(aspect_of(Some(0.0)), 1.0);
        assert_eq!(aspect_of(Some(-2.0)), 1.0);
        assert_eq!(aspect_of(Some(f64::NAN)), 1.0);
        assert_eq!(aspect_of(Some(f64::INFINITY)), 1.0);
        assert_eq!(aspect_of(Some(0.01)), 0.25);
        assert_eq!(aspect_of(Some(100.0)), 4.0);
        assert_eq!(aspect_of(Some(1.5)), 1.5);
    }

    #[test]
    fn the_row_height_follows_the_width_as_on_the_web_page() {
        assert_eq!(row_height_for(599.0), 120.0);
        assert_eq!(row_height_for(600.0), 160.0);
        assert_eq!(row_height_for(1099.0), 160.0);
        assert_eq!(row_height_for(1100.0), 200.0);
    }

    #[test]
    fn nothing_to_lay_out_gives_no_rows() {
        assert!(justify(Vec::new(), 390.0, 120.0, 3.0).is_empty());
        assert!(justify(some(&[1.0]), 0.0, 120.0, 3.0).is_empty());
        assert!(justify(some(&[1.0]), -5.0, 120.0, 3.0).is_empty());
    }

    #[test]
    fn items_are_grouped_by_day_in_the_order_given_and_undated_items_form_their_own_group() {
        let groups = group_by_day(vec![
            item("a", Some("2026-10-18T10:00:00")),
            item("b", Some("2026-10-18T09:00:00")),
            item("c", Some("2026-10-17T23:00:00")),
            item("d", None),
            item("e", None),
            item("f", Some("2026-10-18T08:00:00")),
        ]);
        let shape: Vec<(Option<&str>, Vec<&str>)> = groups
            .iter()
            .map(|g| {
                (
                    g.day.as_deref(),
                    g.items.iter().map(|i| i.id.as_str()).collect(),
                )
            })
            .collect();
        assert_eq!(
            shape,
            vec![
                (Some("2026-10-18"), vec!["a", "b"]),
                (Some("2026-10-17"), vec!["c"]),
                (None, vec!["d", "e"]),
                (Some("2026-10-18"), vec!["f"]),
            ]
        );
        assert!(group_by_day(Vec::new()).is_empty());
    }

    #[test]
    fn a_day_split_across_two_loads_is_joined_into_one_group() {
        let before = group_by_day(vec![
            item("a", Some("2026-10-19T10:00:00")),
            item("b", Some("2026-10-18T10:00:00")),
        ]);
        let after = group_by_day(vec![
            item("c", Some("2026-10-18T09:00:00")),
            item("d", Some("2026-10-17T09:00:00")),
        ]);
        let joined = join_days(before, after);
        assert_eq!(joined.len(), 3);
        assert_eq!(joined[1].day.as_deref(), Some("2026-10-18"));
        let ids: Vec<&str> = joined[1].items.iter().map(|i| i.id.as_str()).collect();
        assert_eq!(ids, vec!["b", "c"]);
        assert_eq!(join_days(Vec::new(), joined.clone()), joined);
    }
}
