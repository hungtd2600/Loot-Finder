use crate::image::{Frame, Rect};

const COLUMNS: usize = 12;
const ROWS: usize = 18;
pub const GLYPH_BYTES: usize = COLUMNS * ROWS + 1;
pub const RECORD_BYTES: usize = GLYPH_BYTES + 1;
const LOOT_FOUR_ON_SNOW: &[u8; RECORD_BYTES] =
    include_bytes!("../calibration/s21-vi/loot-four-on-snow.bin");

pub fn glyphs(frame: &Frame, rect: Rect) -> Option<Vec<Vec<u8>>> {
    isolate_glyphs(loot_mask(frame, rect)?, rect)
}

fn loot_mask(frame: &Frame, rect: Rect) -> Option<Vec<bool>> {
    if !frame.contains(rect) || rect.w > 1024 || rect.h > 180 || rect.h < 8 {
        return None;
    }
    let area = rect.w * rect.h;
    let mut mask = Vec::with_capacity(area);
    for y in 0..rect.h {
        for x in 0..rect.w {
            // The loot panel uses pale strokes normally and yellow strokes for boosted loot.
            let [r, g, b] = frame.rgb(rect.x + x, rect.y + y);
            let light = frame.luma(rect.x + x, rect.y + y);
            let pale = light >= 192 && r.max(g).max(b) - r.min(g).min(b) <= 45;
            let yellow = r >= 215 && g >= 205 && g.saturating_sub(b) >= 35 && r.abs_diff(g) <= 48;
            mask.push(pale || yellow);
        }
    }
    let columns = ink_per_column(&mask, rect.w);
    if let (Some(first), Some(end)) = (
        columns.iter().position(|&ink| ink > 0),
        columns.iter().rposition(|&ink| ink > 0),
    ) {
        let start = columns[..=end].iter().rposition(|&ink| ink == 0).map_or(0, |x| x + 1);
        if first <= rect.h / 2 && end + 1 - start > rect.h {
            if let Some(previous) = columns[..start].iter().rposition(|&ink| ink > 0) {
                // A wide bright region to the right of the number can belong to the map.
                if start - previous - 1 >= rect.h / 2 {
                    for row in mask.chunks_exact_mut(rect.w) {
                        row[start..].fill(false);
                    }
                }
            }
        }
    }
    Some(mask)
}

fn isolate_glyphs(mask: Vec<bool>, rect: Rect) -> Option<Vec<Vec<u8>>> {
    let (mask, bounds) = segment(mask, rect)?;
    Some(bounds.into_iter().map(|digit| normalize(&mask, rect.w, digit)).collect())
}

fn segment(mut mask: Vec<bool>, rect: Rect) -> Option<(Vec<bool>, Vec<Rect>)> {
    let columns = ink_per_column(&mask, rect.w);
    let bounds = split_glyphs(&mask, &columns, rect).or_else(|| {
        // Background specks can bridge a gap or widen a neighboring digit.
        remove_short_components(&mut mask, rect);
        split_glyphs(&mask, &ink_per_column(&mask, rect.w), rect)
    })?;
    Some((mask, bounds))
}

fn ink_per_column(mask: &[bool], width: usize) -> Vec<usize> {
    let mut columns = vec![0usize; width];
    for row in mask.chunks_exact(width) {
        for (ink, present) in columns.iter_mut().zip(row) {
            *ink += usize::from(*present);
        }
    }
    columns
}

fn remove_short_components(mask: &mut [bool], rect: Rect) {
    let mut visited = vec![false; mask.len()];
    let mut points = Vec::new();
    for start in 0..mask.len() {
        if !mask[start] || visited[start] {
            continue;
        }
        points.clear();
        points.push(start);
        visited[start] = true;
        let mut cursor = 0;
        let mut top = start / rect.w;
        let mut bottom = top;
        while let Some(&index) = points.get(cursor) {
            cursor += 1;
            let x = index % rect.w;
            let y = index / rect.w;
            top = top.min(y);
            bottom = bottom.max(y);
            for row in y.saturating_sub(1)..=(y + 1).min(rect.h - 1) {
                for col in x.saturating_sub(1)..=(x + 1).min(rect.w - 1) {
                    let neighbor = row * rect.w + col;
                    if mask[neighbor] && !visited[neighbor] {
                        visited[neighbor] = true;
                        points.push(neighbor);
                    }
                }
            }
        }
        if bottom + 1 - top < rect.h * 2 / 5 {
            for &index in &points {
                mask[index] = false;
            }
        }
    }
}

fn split_glyphs(mask: &[bool], columns: &[usize], rect: Rect) -> Option<Vec<Rect>> {
    let mut results = Vec::new();
    let mut x = 0;
    while x < rect.w {
        if columns[x] == 0 {
            x += 1;
            continue;
        }
        let start = x;
        while x < rect.w && columns[x] > 0 {
            x += 1;
        }
        let mut top = rect.h;
        let mut bottom = 0;
        let mut ink = 0;
        for y in 0..rect.h {
            let count = mask[y * rect.w + start..y * rect.w + x].iter().filter(|v| **v).count();
            if count > 0 {
                top = top.min(y);
                bottom = y + 1;
                ink += count;
            }
        }
        let height = bottom.saturating_sub(top);
        let width = x - start;
        // Skip a small grouping separator, or reject a blob that cannot be one digit.
        if height < rect.h * 2 / 5 && (ink <= rect.h || height <= 3) {
            continue;
        }
        if height < rect.h * 2 / 5 || width > height || ink < height || results.len() >= 9 {
            return None;
        }
        results.push(Rect { x: start, y: top, w: width, h: height });
    }
    (!results.is_empty()).then_some(results)
}

fn normalize(mask: &[bool], stride: usize, digit: Rect) -> Vec<u8> {
    let mut normalized = Vec::with_capacity(GLYPH_BYTES);
    normalized.push((digit.w * 120 / digit.h) as u8);
    for v in 0..ROWS {
        for u in 0..COLUMNS {
            let y = digit.y + (2 * v + 1) * digit.h / (2 * ROWS);
            let x = digit.x + (2 * u + 1) * digit.w / (2 * COLUMNS);
            normalized.push(u8::from(mask[y * stride + x]));
        }
    }
    normalized
}

pub fn label(frame: &Frame, rect: Rect, answer: &[u8]) -> Option<Vec<u8>> {
    let glyphs = glyphs(frame, rect)?;
    if glyphs.len() != answer.len() || !answer.iter().all(u8::is_ascii_digit) {
        return None;
    }
    let mut records = Vec::with_capacity(glyphs.len() * RECORD_BYTES);
    for (glyph, digit) in glyphs.into_iter().zip(answer) {
        records.push(*digit - b'0');
        records.extend(glyph);
    }
    Some(records)
}

pub fn loot_value(frame: &Frame, rect: Rect, samples: &[u8]) -> Option<i32> {
    read_loot(frame, rect, samples, false)
}

pub fn loot_lower_bound(frame: &Frame, rect: Rect, samples: &[u8]) -> Option<i32> {
    read_loot(frame, rect, samples, true)
}

fn read_loot(frame: &Frame, mut rect: Rect, samples: &[u8], lower_only: bool) -> Option<i32> {
    if !frame.contains(rect) {
        return None;
    }
    // The saved box can come from a house with fewer digits. Keep its left edge
    // at the first digit and allow extra space for a longer amount.
    rect.w = (rect.w + rect.h).min(1024).min(frame.size().0 - rect.x);
    let mut mask = loot_mask(frame, rect)?;
    remove_short_components(&mut mask, rect);
    let columns = ink_per_column(&mask, rect.w);
    let first = columns.iter().position(|&ink| ink > 0)?;
    if first > rect.h / 2 {
        return None;
    }
    // The crop starts next to the resource icon and includes space for longer amounts.
    // A gap wider than the group separator ends the number, before any artwork to its right.
    let separator = rect.h * 3 / 5;
    if let Some(cut) = columns[first..].windows(separator).position(|gap| gap.iter().all(|&ink| ink == 0)) {
        for row in mask.chunks_exact_mut(rect.w) {
            row[first + cut..].fill(false);
        }
    }
    let (mask, bounds) = segment(mask, rect)?;
    let last = bounds.last()?;
    if last.x + last.w == rect.w {
        return None;
    }
    if !lower_only {
        if bounds.len() > 9 { return None; }
        let glyphs: Vec<_> = bounds.iter().map(|b| normalize(&mask, rect.w, *b)).collect();
        return recognize(&glyphs, samples.chunks_exact(RECORD_BYTES))
            .or_else(|| recognize(&glyphs, samples.chunks_exact(RECORD_BYTES)
                .chain(std::iter::once(LOOT_FOUR_ON_SNOW.as_slice()))));
    }
    let leading = [normalize(&mask, rect.w, *bounds.first()?)];
    let records = samples.chunks_exact(RECORD_BYTES);
    let digit = recognize(&leading, records.clone())
        .or_else(|| recognize(&leading, records.chain(std::iter::once(LOOT_FOUR_ON_SNOW.as_slice()))))?;
    minimum_value(digit, bounds.len())
}

fn minimum_value(digit: i32, count: usize) -> Option<i32> {
    if digit == 0 && count > 1 {
        return None;
    }
    Some(digit * 10_i32.pow((count - 1) as u32))
}

#[cfg(any(target_os = "android", test))]
pub fn troop_count(frame: &Frame, rect: Rect, samples: &[u8], gray: bool) -> Option<i32> {
    if !frame.contains(rect) {
        return None;
    }
    let mut mask = Vec::with_capacity(rect.w * rect.h);
    for y in rect.y..rect.y + rect.h {
        for x in rect.x..rect.x + rect.w {
            let [r, g, b] = frame.rgb(x, y);
            mask.push(r.min(g).min(b) >= if gray { 115 } else { 194 } &&
                r.max(g).max(b) - r.min(g).min(b) <= 45);
        }
    }
    let columns = ink_per_column(&mask, rect.w);
    // Skip the multiplication sign. It is the first tall mark in the counter.
    let start = columns.iter().position(|&ink| ink >= 2)?;
    let gap = columns[start..].iter().position(|&ink| ink < 2)? + start;
    if gap - start < 8 || gap - start > 24 {
        return None;
    }
    for row in mask.chunks_exact_mut(rect.w) {
        row[..=gap].fill(false);
    }
    let glyphs = isolate_glyphs(mask, rect)?;
    if glyphs.len() > 3 {
        return None;
    }
    recognize(&glyphs, samples.chunks_exact(RECORD_BYTES)).or_else(|| {
        // A narrow single 1 is sensitive to the selected card's pixel alignment.
        // Require a clear margin over every other digit for this fallback.
        if glyphs.len() != 1 { return None; }
        recognize_with_limits(&glyphs, samples.chunks_exact(RECORD_BYTES), 48, 35)
            .filter(|&count| count == 1)
    }).filter(|&count| (count == 0) == gray)
}

fn recognize<'a>(glyphs: &[Vec<u8>], samples: impl Iterator<Item = &'a [u8]> + Clone) -> Option<i32> {
    recognize_with_limits(glyphs, samples, 42, 9)
}

fn recognize_with_limits<'a>(glyphs: &[Vec<u8>], samples: impl Iterator<Item = &'a [u8]> + Clone, maximum: usize, margin: usize) -> Option<i32> {
    let mut value = 0i32;
    for glyph in glyphs {
        let mut best = [usize::MAX; 10];
        for sample in samples.clone() {
            let digit = sample[0] as usize;
            if digit >= 10 {
                return None;
            }
            let diff = glyph[0].abs_diff(sample[1]) as usize * 2
                + glyph[1..].iter().zip(&sample[2..]).filter(|(a, b)| a != b).count();
            best[digit] = best[digit].min(diff);
        }
        let winner = best.iter().enumerate().min_by_key(|(_, d)| *d)?.0;
        let score = best[winner];
        let runner_up = best.iter().enumerate().filter(|(d, _)| *d != winner).map(|(_, s)| *s).min()?;
        if score > maximum || runner_up.saturating_sub(score) < margin {
            return None;
        }
        value = value.checked_mul(10)?.checked_add(winner as i32)?;
    }
    Some(value)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn leading_digit_and_length_determine_the_lower_bound() {
        assert_eq!(minimum_value(9, 6), Some(900_000));
        assert_eq!(minimum_value(1, 7), Some(1_000_000));
        assert_eq!(minimum_value(2, 7), Some(2_000_000));
        assert_eq!(minimum_value(1, 5), Some(10_000));
        assert_eq!(minimum_value(0, 1), Some(0));
        assert_eq!(minimum_value(0, 2), None);
    }

    #[test]
    fn loot_reads_the_final_digit_beyond_the_saved_box() {
        let (width, height) = (85, 20);
        let mut pixels = vec![0; width * height * 4];
        for x in [2, 11, 20, 34, 43, 52, 66] {
            for y in 3..17 {
                for col in x..x + 5 {
                    let offset = (y * width + col) * 4;
                    pixels[offset..offset + 3].fill(255);
                }
            }
        }
        let frame = Frame::new(&pixels, width, height, width * 4).unwrap();
        let region = Rect { x: 0, y: 0, w: 63, h: height };
        let model = label(&frame, Rect { w: 9, ..region }, b"2").unwrap();
        assert_eq!(loot_lower_bound(&frame, region, &model), Some(2_000_000));
        assert_eq!(loot_value(&frame, region, &model), Some(2_222_222));

        let clipped = Frame::new(&pixels, 69, height, width * 4).unwrap();
        assert_eq!(loot_lower_bound(&clipped, region, &model), None);
        assert_eq!(loot_value(&clipped, region, &model), None);
    }

    #[test]
    fn short_background_component_does_not_merge_two_digits() {
        let rect = Rect { x: 0, y: 0, w: 30, h: 20 };
        let mut pixels = vec![0; rect.w * rect.h * 4];
        let mut mark = |x, y| {
            let offset: usize = (y * rect.w + x) * 4;
            pixels[offset..offset + 3].fill(255);
        };
        for y in 2..17 {
            for x in (2..8).chain(17..23) {
                mark(x, y);
            }
        }
        for x in 8..17 {
            mark(x, 19);
        }
        let frame = Frame::new(&pixels, rect.w, rect.h, rect.w * 4).unwrap();
        assert_eq!(glyphs(&frame, rect).unwrap().len(), 2);
    }
}
