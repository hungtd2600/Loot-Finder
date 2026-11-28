use crate::image::{button_signature, Frame, Rect, BUTTON_BYTES};

const TOP: usize = 890;
const BOTTOM: usize = 1068;
const WIDTH: usize = 135;

#[derive(Clone, Copy)]
pub(super) struct Card {
    pub left: usize,
    dy: i32,
}

impl Card {
    pub(super) fn portrait(self) -> Rect {
        Rect { x: self.left + 11, y: (936 + self.dy) as usize, w: WIDTH - 22, h: 79 }
    }

    pub(super) fn counter(self) -> Rect {
        Rect { x: self.left + 30, y: (895 + self.dy) as usize, w: WIDTH - 39, h: 33 }
    }

    pub(super) fn current_counter(self, frame: &Frame) -> Rect {
        // The selected card grows slightly. Its white top border moves with the counter.
        let selected_top = (878..896).rev().find(|&y| {
            (14..115).step_by(5).filter(|&dx| {
                let [r, g, b] = frame.rgb(self.left + dx, y);
                r.min(g).min(b) >= 205
            }).count() >= 15
        });
        match selected_top {
            Some(border) => Rect { x: self.left + 24, y: border + 1, w: 106, h: 33 },
            None => self.counter(),
        }
    }
}

fn cards(frame: &Frame) -> Vec<Card> {
    if frame.size() != (2400, 1080) {
        return Vec::new();
    }
    let edge = |x: usize, offset: isize| {
        [914, 933, 952, 972, 992, 1012, 1032, 1049].iter().filter(|&&y| {
            let border = frame.luma(x, y);
            let inner = frame.luma(x.checked_add_signed(offset).unwrap(), y);
            border <= 89 && inner.saturating_sub(border) >= 21
        }).count()
    };
    let mut candidates: Vec<_> = (26..2400 - WIDTH - 26).filter_map(|x| {
        let left = edge(x, 4);
        let right = edge(x + WIDTH - 2, -4);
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
pub(super) enum LookupError { Absent, Uncertain }

pub(super) fn lookup(frame: &Frame, model: &[u8], hero: bool) -> Result<(Card, bool), LookupError> {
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

pub(super) fn hero_deployed(frame: &Frame, left: usize) -> bool {
    // The card extends upwards when deployed, with a health bar in a dark frame.
    (848..=870).any(|y| {
        let dark = |row| (15..118).step_by(4).filter(|dx| frame.luma(left + dx, row) <= 70).count();
        dark(y - 2) >= 21 && dark(y + 13) >= 19 && (15..71).step_by(4).filter(|dx| {
            let [r, g, b] = frame.rgb(left + dx, y + 2);
            r.max(g) >= 145 && r.max(g).saturating_sub(b) >= 65
        }).count() >= 5
    })
}

pub(super) fn ability_spent(frame: &Frame, left: usize) -> bool {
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

pub(super) fn track(frame: &Frame, model: &[u8], left: usize, hero: bool) -> Option<(Card, bool)> {
    // The selection highlight can replace the dark card edges used to locate a new card.
    let mut best = None;
    for dx in [0, -2, 2, -4, 4, -6, 6, -8, 8] {
        for dy in [0, -3, 3, -6, 6, -9, 9, -12] {
            let card = Card { left: left.checked_add_signed(dx)?, dy };
            let signature = button_signature(frame, card.portrait())?;
            let score = correlation(model, &signature, hero);
            if score >= 0.96 {
                return Some((card, is_gray(&signature)));
            }
            if score >= 0.85 && best.is_none_or(|(previous, _, _)| score > previous) {
                best = Some((score, card, is_gray(&signature)));
            }
        }
    }
    best.map(|(_, card, gray)| (card, gray))
}
