use super::Screen;
use crate::image::{button_signature, Frame, Rect, BUTTON_BYTES};

const CALIBRATED_SIZE: (usize, usize) = (2400, 1080);

struct Patch {
    rect: Rect,
    colors: &'static [u8],
}

macro_rules! patch {
    ($name:literal, $x:expr, $y:expr, $w:expr, $h:expr) => {
        Patch {
            rect: Rect { x: $x, y: $y, w: $w, h: $h },
            colors: include_bytes!(concat!("../../calibration/s21-vi/", $name, ".bin")),
        }
    };
}

const BATTLE: Patch = patch!("battle", 82, 872, 190, 179);
const BUILD: Patch = patch!("build", 2133, 872, 181, 179);
const FIND: Patch = patch!("find", 143, 739, 407, 61);
const MULTIPLAYER: Patch = patch!("multiplayer", 75, 51, 323, 71);
const ATTACK: Patch = patch!("attack", 1781, 944, 350, 62);
const ARMY: Patch = patch!("army", 455, 72, 316, 49);
const SPLASH: Patch = patch!("splash", 1726, 232, 345, 316);
const PREVIEW: Patch = patch!("preview", 79, 768, 215, 70);
const SURRENDER: Patch = patch!("surrender", 80, 773, 211, 63);
const END_BATTLE: Patch = patch!("end-battle", 80, 773, 211, 63);

pub(crate) fn village_visible(frame: &Frame) -> bool {
    frame.size() == CALIBRATED_SIZE && matches(frame, &BATTLE, 12) && matches(frame, &BUILD, 15)
}

pub(crate) fn battle_visible(frame: &Frame) -> bool {
    frame.size() == CALIBRATED_SIZE &&
        (matches(frame, &SURRENDER, 24) || matches(frame, &END_BATTLE, 24))
}

pub(crate) fn return_button(frame: &Frame) -> Option<(i32, i32)> {
    if frame.size() != CALIBRATED_SIZE {
        return None;
    }
    // Only the button is common to both battle results. Its vertical position may vary.
    let colors = include_bytes!("../../calibration/s21-vi/return.bin");
    (650..=994).step_by(3).filter_map(|y| {
        for x in [1105, 1292] {
            let [r, g, b] = frame.rgb(x, y + 12);
            let [rr, gg, bb] = frame.rgb(x, y + 65);
            if !(r > 185 && g > 215 && b < 175 && gg > 145 && rr < 150 && bb < 75) {
                return None;
            }
        }
        let signature = button_signature(frame, Rect { x: 1092, y, w: 219, h: 74 })?;
        let diff: usize = signature.iter().zip(colors).map(|(a,b)| a.abs_diff(*b) as usize).sum();
        (diff <= 12 * BUTTON_BYTES).then_some((diff, y))
    }).min().map(|(_, y)| (1201, y as i32 + 37))
}

pub(super) fn classify(frame: &Frame, next_visible: bool) -> Screen {
    if frame.size() != CALIBRATED_SIZE {
        return if next_visible { Screen::Preview } else { Screen::Unknown };
    }
    if next_visible && matches(frame, &PREVIEW, 16) {
        Screen::Preview
    } else if matches(frame, &ATTACK, 12) && matches(frame, &ARMY, 13) {
        Screen::Army
    } else if matches(frame, &FIND, 13) && matches(frame, &MULTIPLAYER, 13) {
        Screen::Multiplayer
    } else if village_visible(frame) {
        Screen::Village
    } else if matches(frame, &SPLASH, 19) || blank_loading_frame(frame) {
        Screen::Loading
    } else {
        Screen::Unknown
    }
}

fn matches(frame: &Frame, patch: &Patch, max_mean_difference: usize) -> bool {
    button_signature(frame, patch.rect).is_some_and(|colors| {
        colors.iter().zip(patch.colors).map(|(a, b)| a.abs_diff(*b) as usize).sum::<usize>()
            <= BUTTON_BYTES * max_mean_difference
    })
}

fn blank_loading_frame(frame: &Frame) -> bool {
    let (w, h) = frame.size();
    let mut lit = 0;
    let mut dark = 0;
    for y in 1..=5 {
        for x in 1..=9 {
            let [r, g, b] = frame.rgb(x * w / 10, y * h / 6);
            lit += usize::from(r >= 200 && g >= 200 && b >= 200);
            dark += usize::from(r <= 12 && g <= 12 && b <= 12);
        }
    }
    lit >= 37 || dark >= 43
}
