use crate::{digits, image::{button_signature, Frame, Rect, BUTTON_BYTES}};

const TOP: usize = 890;
const BOTTOM: usize = 1068;
const WIDTH: usize = 135;

#[derive(Clone, Copy)]
pub(crate) struct Card {
    pub left: usize,
    dy: i32,
}

pub(crate) struct CountRead {
    pub primary: Option<i32>,
    pub value: Option<i32>,
    pub alternate: bool,
    pub conflict: bool,
}

impl Card {
    pub(crate) fn portrait(self) -> Rect {
        Rect { x: self.left + 11, y: (936 + self.dy) as usize, w: WIDTH - 22, h: 79 }
    }

    pub(crate) fn counter(self) -> Rect {
        Rect { x: self.left + 30, y: (895 + self.dy) as usize, w: WIDTH - 39, h: 33 }
    }

    pub(crate) fn current_counter(self, frame: &Frame) -> Rect {
        match self.selected_border(frame) {
            Some(border) => Rect { x: self.left + 24, y: border + 1, w: 106, h: 33 },
            None => self.counter(),
        }
    }

    pub(crate) fn selected_border(self, frame: &Frame) -> Option<usize> {
        // The selected card grows slightly. Its white top border moves with the counter.
        (878..896).rev().find(|&y| {
            (14..115).step_by(5).filter(|&dx| {
                let [r, g, b] = frame.rgb(self.left + dx, y);
                r.min(g).min(b) >= 205
            }).count() >= 15
        })
    }

    pub(crate) fn diagnostic_bounds(self, width: usize) -> Rect {
        let x = self.left.saturating_sub(8);
        Rect { x, y: 866, w: (WIDTH + 16).min(width - x), h: 208 }
    }

    pub(crate) fn read_count(self, frame: &Frame, samples: &[u8], gray: bool, maximum: Option<i32>) -> CountRead {
        let preferred = self.current_counter(frame);
        let primary = digits::troop_count(frame, preferred, samples, gray);
        let plausible = |count| maximum.is_none_or(|max| count <= max);
        if primary.is_some_and(plausible) {
            return CountRead { primary, value: primary, alternate: false, conflict: false };
        }

        // The selected card expands. The portrait and the bright outline can move
        // by different amounts, so a single estimated crop can clip the multiplier.
        let mut value = None;
        let nominal_y = self.counter().y;
        let top = preferred.y.min(nominal_y).saturating_sub(6);
        let bottom = preferred.y.max(nominal_y) + 6;
        // Even a one-pixel change can include the bright divider under the count.
        for y in top..=bottom {
            let candidate = digits::troop_count(frame, Rect { y, ..preferred }, samples, gray);
            let Some(count) = candidate.filter(|&count| plausible(count)) else { continue };
            if value.is_some_and(|prior| prior != count) {
                return CountRead { primary, value: None, alternate: true, conflict: true };
            }
            value = Some(count);
        }
        CountRead { primary, value, alternate: value.is_some(), conflict: false }
    }
}

fn cards(frame: &Frame) -> Vec<Card> {
    let (width, _) = frame.size();
    if width <= WIDTH + 52 { return Vec::new(); }
    let edge = |x: usize, offset: isize| {
        [914, 933, 952, 972, 992, 1012, 1032, 1049].iter().filter(|&&y| {
            let border = frame.luma(x, y);
            let inner = frame.luma(x.checked_add_signed(offset).unwrap(), y);
            border <= 89 && inner.saturating_sub(border) >= 21
        }).count()
    };
    let mut candidates: Vec<_> = (26..width - WIDTH - 26).filter_map(|x| {
        let left = edge(x, 4);
        let right = (x + WIDTH - 4..=x + WIDTH).map(|right| edge(right, -4)).max().unwrap_or(0);
        (left >= 5 && right >= 5).then_some((left + right, x))
    }).collect();
    candidates.sort_unstable_by(|a, b| b.0.cmp(&a.0).then(a.1.cmp(&b.1)));
    let mut found: Vec<Card> = Vec::new();
    for (_, x) in candidates {
        if found.iter().all(|card| card.left.abs_diff(x) >= WIDTH - 8) {
            found.push(Card { left: x, dy: 0 });
        }
    }
    found.sort_unstable_by_key(|card| card.left);
    found
}

pub(crate) fn bounds_at(frame: &Frame, x: usize, y: usize) -> Option<Rect> {
    if !(TOP..BOTTOM).contains(&y) {
        return None;
    }
    let card = cards(frame).into_iter().find(|card|
        (card.left..card.left + WIDTH).contains(&x)
    )?;
    let signature = button_signature(frame, card.portrait())?;
    (!is_gray(&signature)).then_some(card.portrait())
}

#[cfg(any(target_os = "android", test))]
pub(crate) fn refine_card(frame: &Frame, rough: Rect) -> Option<Rect> {
    if !frame.contains(rough) || rough.w < 24 || rough.h < 60 {
        return None;
    }
    let edge = |vertical: bool, at: usize, span: (usize, usize), inward: isize| {
        let dimension = if vertical { frame.size().0 } else { frame.size().1 };
        let radius = (if vertical { rough.w } else { rough.h }) / 4;
        let span_length = span.1 - span.0;
        let first = at.saturating_sub(radius).max(4);
        let last = (at + radius).min(dimension.saturating_sub(5));
        let positions = (first..=last).map(|index| if inward > 0 { last - (index - first) } else { index });
        let candidates = positions.filter_map(|position| {
            let score: usize = (2..8).map(|step| {
                let sample = span.0 + span_length * step / 10;
                let luma = |pos| if vertical { frame.luma(pos, sample) } else { frame.luma(sample, pos) };
                let border = luma(position);
                let inside = luma(position.checked_add_signed(inward * 3).unwrap());
                let outside = luma(position.checked_add_signed(inward * -3).unwrap());
                if border > 65 { 0 } else { usize::from(inside.min(outside).saturating_sub(border)) }
            }).sum();
            (score >= 180).then_some((score, std::cmp::Reverse(position.abs_diff(at)), position))
        });
        // A neighbouring card can have a stronger rim than the one enclosing the box centre.
        if vertical {
            candidates.into_iter().next().map(|(_, _, position)| position)
        } else {
            candidates.max().map(|(_, _, position)| position)
        }
    };
    let ys = (rough.y, rough.y + rough.h);
    let left = edge(true, rough.x, ys, 1)?;
    let right = edge(true, rough.x + rough.w - 1, ys, -1)? + 1;
    let width = right.checked_sub(left)?;
    let xs = (left, right);
    let top = edge(false, rough.y, xs, 1)?;
    let bottom = edge(false, rough.y + rough.h - 1, xs, -1)? + 1;
    let height = bottom.checked_sub(top)?;
    (width >= rough.w * 2 / 3 && width <= rough.w * 5 / 4 &&
        height >= rough.h * 2 / 3 && height <= rough.h * 5 / 4)
        .then_some(Rect { x: left, y: top, w: width, h: height })
}

fn luma(rgb: &[u8]) -> f64 {
    (77.0 * f64::from(rgb[0]) + 150.0 * f64::from(rgb[1]) + 29.0 * f64::from(rgb[2])) / 256.0
}

fn is_gray(colors: &[u8]) -> bool {
    colors.chunks_exact(3).filter(|pixel|
        pixel.iter().max().unwrap() - pixel.iter().min().unwrap() <= 9
    ).count() * 100 >= BUTTON_BYTES / 3 * 95
}

fn correlation(model: &[u8], candidate: &[u8], hero: bool) -> f64 {
    let (mut a, mut b, mut ab, mut aa, mut bb) = (0.0, 0.0, 0.0, 0.0, 0.0);
    let mut n = 0.0;
    for (index, (left, right)) in model.chunks_exact(3).zip(candidate.chunks_exact(3)).enumerate() {
        // The equipment icon at the top left changes independently of the hero portrait.
        if hero && index / 24 < 4 && index % 24 < 11 {
            continue;
        }
        let (x, y) = (luma(left), luma(right));
        a += x; b += y; aa += x * x; bb += y * y; ab += x * y;
        n += 1.0;
    }
    let denominator = ((aa - a * a / n) * (bb - b * b / n)).sqrt();
    if denominator > 1.0 { (ab - a * b / n) / denominator } else { 0.0 }
}

pub(crate) fn same_portrait(model: &[u8], sample: &[u8], hero: bool) -> bool {
    model.len() == BUTTON_BYTES && sample.len() == BUTTON_BYTES
        && correlation(model, sample, hero) >= 0.91
}

#[derive(Clone, Copy, PartialEq)]
pub(crate) enum LookupError { Absent, Uncertain }

pub(crate) fn lookup(frame: &Frame, model: &[u8], hero: bool) -> Result<(Card, bool), LookupError> {
    let mut matches: Vec<_> = cards(frame).into_iter().filter_map(|card| {
        let signature = button_signature(frame, card.portrait())?;
        let gray = is_gray(&signature);
        let score = correlation(model, &signature, hero);
        Some((score, card, gray))
    }).collect();
    matches.sort_unstable_by(|a, b| b.0.total_cmp(&a.0));
    let &(score, card, gray) = matches.first().ok_or(LookupError::Uncertain)?;
    let margin = matches.get(1).map_or(score, |next| score - next.0);
    if score >= 0.86 && margin >= 0.08 {
        Ok((card, gray))
    } else if score < 0.75 && matches.len() >= 3 {
        Err(LookupError::Absent)
    } else {
        Err(LookupError::Uncertain)
    }
}

pub(crate) fn spell_cards(frame: &Frame, model: &[u8]) -> Vec<(Card, bool)> {
    cards(frame).into_iter().filter_map(|card| {
        let signature = button_signature(frame, card.portrait())?;
        let gray = is_gray(&signature);
        ((gray || similar_color(model, &signature)) && correlation(model, &signature, false) >= 0.91)
            .then_some((card, gray))
    }).collect()
}

fn similar_color(model: &[u8], signature: &[u8]) -> bool {
    let error = model.iter().zip(signature).map(|(a, b)| usize::from(a.abs_diff(*b))).sum::<usize>();
    error <= 27 * BUTTON_BYTES
}

#[cfg(any(target_os = "android", test))]
pub(crate) fn calibration_card(frame: &Frame, kind: i32, model: &[u8], near_x: usize) -> Option<Rect> {
    match kind {
        // Generic card geometry, independent of which troop occupies the slot.
        3 => cards(frame).into_iter()
            .min_by_key(|card| card.left.abs_diff(near_x))
            .filter(|card| card.left.abs_diff(near_x) <= WIDTH / 8)
            .map(|card| Rect { x: card.left, y: TOP, w: WIDTH, h: BOTTOM - TOP }),
        4 | 5 => lookup(frame, model, kind == 5).ok()
            .filter(|(_, gray)| !gray).map(|(card, _)| card.portrait()),
        // The same spell can appear in the army and in Clan Castle reinforcements.
        // Deployment starts with the leftmost occupied matching slot.
        6 => spell_cards(frame, model).into_iter().find(|(_, gray)| !gray)
            .map(|(card, _)| card.portrait()),
        _ => None,
    }
}

pub(crate) fn hero_deployed(frame: &Frame, left: usize) -> bool {
    // The card extends upwards when deployed, with a health bar in a dark frame.
    (848..=870).any(|y| {
        let dark = |row| (15..118).step_by(4).filter(|dx| frame.luma(left + dx, row) <= 70).count();
        dark(y - 2) >= 21 && dark(y + 13) >= 19 && (15..71).step_by(4).filter(|dx| {
            let [r, g, b] = frame.rgb(left + dx, y + 2);
            r.max(g) >= 145 && r.max(g).saturating_sub(b) >= 65
        }).count() >= 5
    })
}

pub(crate) fn ability_spent(frame: &Frame, left: usize) -> bool {
    // The portrait turns gray after the ability fires. The pet icon may still be colored.
    let (mut gray, mut sampled) = (0, 0);
    for y in (910..1035).step_by(4) {
        for dx in (52..122).step_by(4) {
            let [r, g, b] = frame.rgb(left + dx, y);
            gray += usize::from(r.max(g).max(b) - r.min(g).min(b) <= 12);
            sampled += 1;
        }
    }
    gray * 100 >= sampled * 94
}

pub(crate) struct TrackRead {
    pub matched: Option<(Card, bool)>,
    pub score: i32,
    pub refined: bool,
}

pub(crate) fn track(frame: &Frame, model: &[u8], left: usize, hero: bool) -> TrackRead {
    track_card(frame, model, left, hero, false)
}

pub(crate) fn track_spell(frame: &Frame, model: &[u8], left: usize) -> Option<(Card, bool)> {
    track_card(frame, model, left, false, true).matched
}

pub(crate) fn observe_fixed(frame: &Frame, model: &[u8], left: usize, kind: i32, samples: &[u8]) -> [i32; 5] {
    let tracked = track_card(frame, model, left, kind == 1, kind == 2);
    let (card, gray) = tracked.matched.unwrap_or((Card { left, dy: 0 }, false));
    let count = if tracked.matched.is_some() {
        card.read_count(frame, samples, gray, None).value.unwrap_or(-1)
    } else { -1 };
    [count, i32::from(gray), i32::from(hero_deployed(frame, left)),
        i32::from(ability_spent(frame, left)), i32::from(tracked.matched.is_some())]
}

pub(crate) fn slot_diagnostic(frame: &Frame, left: usize) -> Rect {
    Card { left, dy: 0 }.diagnostic_bounds(frame.size().0)
}

fn track_card(frame: &Frame, model: &[u8], left: usize, hero: bool, spell: bool) -> TrackRead {
    // The selection highlight can replace the dark card edges used to locate a new card.
    let probe = |card: Card| {
        let signature = button_signature(frame, card.portrait())?;
        let gray = is_gray(&signature);
        if spell && !gray && !similar_color(model, &signature) {
            return None;
        }
        Some((correlation(model, &signature, hero), card, gray))
    };
    let accept = |score: f64, card, gray, refined| TrackRead {
        matched: (score >= 0.85).then_some((card, gray)),
        score: (score * 1000.0).round() as i32,
        refined,
    };
    let mut best = None;
    for dx in [0, -2, 2, -4, 4, -6, 6, -8, 8] {
        let Some(left) = left.checked_add_signed(dx).filter(|&x| x + WIDTH <= frame.size().0) else { continue };
        for dy in [0, -3, 3, -6, 6, -9, 9, -12] {
            let Some((score, card, gray)) = probe(Card { left, dy }) else { continue };
            if score >= 0.96 {
                return accept(score, card, gray, false);
            }
            if best.is_none_or(|(previous, _, _)| score > previous) {
                best = Some((score, card, gray));
            }
        }
    }
    let Some((mut score, mut card, mut gray)) = best else {
        return TrackRead { matched: None, score: -1, refined: false };
    };
    let mut refined = false;
    if hero && (0.78..0.85).contains(&score) && card.selected_border(frame).is_some() {
        // Resolve pixel offsets between the coarse positions inside the selected slot.
        let coarse = card;
        for dx in -1..=1 {
            let Some(left) = coarse.left.checked_add_signed(dx).filter(|&x| x + WIDTH <= frame.size().0)
                else { continue };
            for dy in -2..=2 {
                if let Some((candidate, area, faded)) = probe(Card { left, dy: coarse.dy + dy }) {
                    if candidate > score {
                        (score, card, gray) = (candidate, area, faded);
                        refined = true;
                    }
                }
            }
        }
    }
    accept(score, card, gray, refined)
}

pub(crate) const DEFAULT_HEROES: [&[u8; BUTTON_BYTES]; 4] = [
    include_bytes!("../calibration/s21-vi/hero-1.bin"),
    include_bytes!("../calibration/s21-vi/hero-2.bin"),
    include_bytes!("../calibration/s21-vi/hero-3.bin"),
    include_bytes!("../calibration/s21-vi/hero-4.bin"),
];
