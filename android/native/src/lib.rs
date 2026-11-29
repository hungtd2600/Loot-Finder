mod digits;
mod image;
#[cfg(any(target_os = "android", test))]
mod navigation;
#[cfg(any(target_os = "android", test))]
mod deployment;

use image::{different_scene, stable_scene, Frame, Rect};

const READ_TIMEOUT_MS: i64 = 8_000;
const NEXT_TIMEOUT_MS: i64 = 25_000;
const REQUIRED_FRAMES: u8 = 3;
const THRESHOLD_STEPS: [i32; 3] = [100_000, 100_000, 1_000];

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Action {
    Wait = 0,
    Next = 1,
    Match = 2,
    ChangeUnconfirmed = 3,
    PreviewTimeout = 5,
    BaseChanged = 6,
}

struct Observation {
    next_visible: bool,
    scene: Vec<u8>,
    lower_bounds: [Option<i32>; 3],
}

struct Sample {
    scene: Vec<u8>,
    lower_bounds: [Option<i32>; 3],
    scene_count: u8,
    bounds_count: u8,
}

#[derive(Default)]
struct Stable {
    sample: Option<Sample>,
}

impl Stable {
    fn update(&mut self, scene: &[u8], lower_bounds: [Option<i32>; 3]) -> (u8, u8) {
        if let Some(sample) = self.sample.as_mut() {
            if stable_scene(&sample.scene, scene) {
                sample.scene_count = sample.scene_count.saturating_add(1);
                if sample.lower_bounds == lower_bounds {
                    sample.bounds_count = sample.bounds_count.saturating_add(1);
                } else {
                    sample.lower_bounds = lower_bounds;
                    sample.bounds_count = 1;
                }
                return (sample.scene_count, sample.bounds_count);
            }
        }
        self.sample = Some(Sample { scene: scene.to_vec(), lower_bounds, scene_count: 1, bounds_count: 1 });
        (1, 1)
    }
}

struct PendingNext {
    deadline: i64,
    old_scene: Vec<u8>,
    saw_transition: bool,
    stable: Stable,
}

pub struct Finder {
    thresholds: [i32; 3],
    deadline: Option<i64>,
    stable: Stable,
    pending: Option<PendingNext>,
    stopped: bool,
}

impl Finder {
    pub fn new(thresholds: [i32; 3]) -> Self {
        Self { thresholds, deadline: None, stable: Stable::default(), pending: None, stopped: false }
    }

    fn advance(&mut self, at: i64, obs: Observation) -> (Action, Option<[i32; 3]>) {
        if self.stopped {
            return (Action::Wait, None);
        }
        if let Some(pending) = self.pending.as_mut() {
            if at >= pending.deadline {
                self.stopped = true;
                return (Action::ChangeUnconfirmed, None);
            }
            if !obs.next_visible {
                pending.saw_transition = true;
                pending.stable = Stable::default();
                return (Action::Wait, None);
            }
            if !pending.saw_transition || !different_scene(&pending.old_scene, &obs.scene) {
                pending.stable = Stable::default();
                return (Action::Wait, None);
            }
            if pending.stable.update(&obs.scene, [None; 3]).0 < REQUIRED_FRAMES {
                return (Action::Wait, None);
            }
            self.pending = None;
            self.deadline = None;
            self.stable = Stable::default();
            return (Action::BaseChanged, None);
        }

        let deadline = *self.deadline.get_or_insert(at + READ_TIMEOUT_MS);
        let (scene_count, bounds_count) = if obs.next_visible {
            self.stable.update(&obs.scene, obs.lower_bounds)
        } else {
            self.stable = Stable::default();
            (0, 0)
        };
        if bounds_count >= REQUIRED_FRAMES && obs.lower_bounds.iter().zip(self.thresholds)
            .all(|(bound, limit)| bound.is_some_and(|minimum| minimum >= limit)) {
            self.stopped = true;
            return (Action::Match, Some(obs.lower_bounds.map(|bound| bound.unwrap_or(-1))));
        }
        let can_skip = bounds_count >= REQUIRED_FRAMES && obs.lower_bounds.iter().zip(self.thresholds)
            .any(|(bound, limit)| bound.is_some_and(|minimum| minimum < limit));
        if !can_skip {
            if at < deadline {
                return (Action::Wait, None);
            }
            if scene_count < REQUIRED_FRAMES {
                self.stopped = true;
                return (Action::PreviewTimeout, None);
            }
        }
        self.pending = Some(PendingNext {
            deadline: at + NEXT_TIMEOUT_MS,
            old_scene: obs.scene,
            saw_transition: false,
            stable: Stable::default(),
        });
        (Action::Next, None)
    }
}

struct Profile {
    loot: [Rect; 3],
    button: Rect,
    scene: Rect,
    button_model: Vec<u8>,
    digits: Vec<u8>,
}

impl Profile {
    fn observe(&self, frame: &Frame, read_loot: bool) -> Option<Observation> {
        let next = image::button_signature(frame, self.button)?;
        let next_visible = image::matching_button(&self.button_model, &next);
        let lower_bounds = if next_visible && read_loot {
            self.loot.map(|rect| digits::loot_lower_bound(frame, rect, &self.digits))
        } else {
            [None; 3]
        };
        let scene = image::scene_signature(frame, self.scene)?;
        Some(Observation { next_visible, scene, lower_bounds })
    }
}

#[cfg(target_os = "android")]
mod android;

#[cfg(test)]
mod tests {
    use super::*;

    const LIMITS: [i32; 3] = [1_000_000, 1_000_000, 10_000];
    const LOOT: [i32; 3] = [900_000, 1_000_000, 10_000];

    fn frame(next_visible: bool, color: u8, loot: Option<[i32; 3]>) -> Observation {
        Observation {
            next_visible,
            scene: vec![color; image::SCENE_BYTES],
            lower_bounds: loot.map_or([None; 3], |values| values.map(Some)),
        }
    }

    #[test]
    fn identical_loot_is_read_again_only_after_verified_change() {
        let mut bot = Finder::new(LIMITS);
        for t in 0..2 {
            assert_eq!(bot.advance(t, frame(true, 40, Some(LOOT))).0, Action::Wait);
        }
        assert_eq!(bot.advance(2, frame(true, 40, Some(LOOT))).0, Action::Next);
        // Different-looking frames while the old preview remains cannot confirm the change.
        for t in 3..7 {
            assert_eq!(bot.advance(t, frame(true, 200, Some(LOOT))).0, Action::Wait);
        }
        assert_eq!(bot.advance(7, frame(false, 250, None)).0, Action::Wait);
        for t in 8..10 {
            assert_eq!(bot.advance(t, frame(true, 180, Some(LOOT))).0, Action::Wait);
        }
        assert_eq!(bot.advance(10, frame(true, 180, Some(LOOT))).0, Action::BaseChanged);
        for t in 11..13 {
            assert_eq!(bot.advance(t, frame(true, 180, Some(LOOT))).0, Action::Wait);
        }
        assert_eq!(bot.advance(13, frame(true, 180, Some(LOOT))).0, Action::Next);
    }

    #[test]
    fn returning_to_old_house_after_clouds_pauses_without_second_tap() {
        let mut bot = Finder::new(LIMITS);
        for t in 0..3 {
            bot.advance(t, frame(true, 40, Some(LOOT)));
        }
        bot.advance(120, frame(false, 250, None));
        let deadline = 2 + NEXT_TIMEOUT_MS;
        for t in [400, 600, 800, 12_002, deadline - 1] {
            assert_eq!(bot.advance(t, frame(true, 42, Some(LOOT))).0, Action::Wait);
        }
        assert_eq!(bot.advance(deadline, frame(true, 42, Some(LOOT))).0, Action::ChangeUnconfirmed);
        assert_eq!(bot.advance(deadline + 1, frame(true, 180, Some(LOOT))).0, Action::Wait);
    }

    #[test]
    fn unreadable_loot_skips_once_after_stable_preview_times_out() {
        let mut bot = Finder::new(LIMITS);
        assert_eq!(bot.advance(0, frame(true, 50, None)).0, Action::Wait);
        assert_eq!(bot.advance(5_000, frame(true, 50, None)).0, Action::Wait);
        assert_eq!(bot.advance(READ_TIMEOUT_MS, frame(true, 50, None)).0, Action::Next);
        assert_eq!(bot.advance(READ_TIMEOUT_MS + 1, frame(true, 50, None)).0, Action::Wait);
    }

    #[test]
    fn hidden_or_unstable_next_pauses_at_read_deadline() {
        for last_frame_visible in [false, true] {
            let mut bot = Finder::new(LIMITS);
            bot.advance(0, frame(true, 50, None));
            bot.advance(5_000, frame(false, 50, None));
            assert_eq!(bot.advance(READ_TIMEOUT_MS, frame(last_frame_visible, 50, None)).0, Action::PreviewTimeout);
        }
    }

    #[test]
    fn exact_threshold_matches_once_and_higher_threshold_skips() {
        let mut bot = Finder::new(LIMITS);
        for t in 0..2 {
            assert_eq!(bot.advance(t, frame(true, 50, Some(LIMITS))).0, Action::Wait);
        }
        assert_eq!(bot.advance(2, frame(true, 50, Some(LIMITS))), (Action::Match, Some(LIMITS)));
        assert_eq!(bot.advance(3, frame(true, 50, Some(LIMITS))).0, Action::Wait);
        let mut bot = Finder::new([1_200_000, LIMITS[1], LIMITS[2]]);
        for t in 0..2 {
            assert_eq!(bot.advance(t, frame(true, 50, Some(LIMITS))).0, Action::Wait);
        }
        assert_eq!(bot.advance(2, frame(true, 50, Some(LIMITS))).0, Action::Next);
    }
}
