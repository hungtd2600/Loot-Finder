mod screen;
pub(crate) use screen::{battle_visible, return_button, village_visible};

use crate::image::Frame;
use screen::classify;

const OPEN_TIMEOUT_MS: i64 = 45_000;
const UNKNOWN_TIMEOUT_MS: i64 = 2_500;
const MENU_TIMEOUT_MS: i64 = 15_000;
const MATCHMAKING_TIMEOUT_MS: i64 = 60_000;
const ZOOM_SETTLE_MS: i64 = 1_400;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Screen {
    Village,
    Multiplayer,
    Army,
    Preview,
    Loading,
    Unknown,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[repr(i32)]
pub enum Step {
    Wait = 0,
    Pinch = 7,
    Battle = 8,
    Find = 9,
    Attack = 10,
    Unknown = 11,
    BattleUnconfirmed = 13,
    FindUnconfirmed = 14,
    AttackUnconfirmed = 15,
    PreviewReady = 16,
}

struct Transition {
    target: Screen,
    deadline: i64,
    timeout: Step,
}

pub struct Navigation {
    opened_at: Option<i64>,
    last_screen: Screen,
    repeated: u8,
    unknown_since: Option<i64>,
    transition: Option<Transition>,
    pinch_settled_at: Option<i64>,
    stopped: bool,
}

impl Default for Navigation {
    fn default() -> Self {
        Self {
            opened_at: None,
            last_screen: Screen::Unknown,
            repeated: 0,
            unknown_since: None,
            transition: None,
            pinch_settled_at: None,
            stopped: false,
        }
    }
}

impl Navigation {
    pub fn step(&mut self, at: i64, frame: &Frame, next_visible: bool) -> Step {
        self.advance(at, classify(frame, next_visible))
    }

    fn advance(&mut self, at: i64, screen: Screen) -> Step {
        if self.stopped {
            return Step::Wait;
        }
        let opened_at = *self.opened_at.get_or_insert(at);
        if self.last_screen == screen {
            self.repeated = self.repeated.saturating_add(1);
        } else {
            self.repeated = 1;
            self.last_screen = screen;
        }
        if let Some(transition) = &self.transition {
            if at >= transition.deadline {
                return self.stop(transition.timeout);
            }
            if screen != transition.target || self.repeated < 3 {
                return Step::Wait;
            }
            self.transition = None;
        }
        if screen == Screen::Loading {
            self.unknown_since = None;
            return if at - opened_at >= OPEN_TIMEOUT_MS {
                self.stop(Step::Unknown)
            } else {
                Step::Wait
            };
        }
        if screen == Screen::Unknown {
            let since = *self.unknown_since.get_or_insert(at);
            return if at - since >= UNKNOWN_TIMEOUT_MS || at - opened_at >= OPEN_TIMEOUT_MS {
                self.stop(Step::Unknown)
            } else {
                Step::Wait
            };
        }
        self.unknown_since = None;
        if self.repeated < 3 {
            return Step::Wait;
        }
        match screen {
            Screen::Village => self.village(at),
            Screen::Multiplayer => self.wait_for(at, Step::Find),
            Screen::Army => self.wait_for(at, Step::Attack),
            Screen::Preview => self.stop(Step::PreviewReady),
            Screen::Loading | Screen::Unknown => Step::Wait,
        }
    }

    fn village(&mut self, at: i64) -> Step {
        match self.pinch_settled_at {
            Some(ready_at) if at >= ready_at => self.wait_for(at, Step::Battle),
            Some(_) => Step::Wait,
            None => {
                self.pinch_settled_at = Some(at + ZOOM_SETTLE_MS);
                Step::Pinch
            }
        }
    }

    fn wait_for(&mut self, at: i64, step: Step) -> Step {
        let (target, duration, timeout) = match step {
            Step::Battle => (Screen::Multiplayer, MENU_TIMEOUT_MS, Step::BattleUnconfirmed),
            Step::Find => (Screen::Army, MENU_TIMEOUT_MS, Step::FindUnconfirmed),
            Step::Attack => (Screen::Preview, MATCHMAKING_TIMEOUT_MS, Step::AttackUnconfirmed),
            _ => unreachable!(),
        };
        self.transition = Some(Transition { target, deadline: at + duration, timeout });
        step
    }

    fn stop(&mut self, step: Step) -> Step {
        self.stopped = true;
        step
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn stable(nav: &mut Navigation, at: i64, screen: Screen) -> Step {
        nav.advance(at, screen);
        nav.advance(at + 180, screen);
        nav.advance(at + 360, screen)
    }

    #[test]
    fn pinches_once_then_opens_battle_after_settling() {
        let mut nav = Navigation::default();
        assert_eq!(stable(&mut nav, 0, Screen::Village), Step::Pinch);
        assert_eq!(nav.advance(1_000, Screen::Village), Step::Wait);
        assert_eq!(nav.advance(1_760, Screen::Village), Step::Battle);
        assert_eq!(stable(&mut nav, 2_200, Screen::Multiplayer), Step::Find);
        assert_eq!(stable(&mut nav, 3_000, Screen::Army), Step::Attack);
        assert_eq!(stable(&mut nav, 9_000, Screen::Loading), Step::Wait);
        assert_eq!(stable(&mut nav, 11_000, Screen::Preview), Step::PreviewReady);
    }

    #[test]
    fn reports_the_attempted_button_without_repeating_it() {
        for (screen, first, timeout, duration) in [
            (Screen::Village, Step::Battle, Step::BattleUnconfirmed, MENU_TIMEOUT_MS),
            (Screen::Multiplayer, Step::Find, Step::FindUnconfirmed, MENU_TIMEOUT_MS),
            (Screen::Army, Step::Attack, Step::AttackUnconfirmed, MATCHMAKING_TIMEOUT_MS),
        ] {
            let mut nav = Navigation::default();
            let initial = stable(&mut nav, 0, screen);
            let tapped_at = if screen == Screen::Village { 360 + ZOOM_SETTLE_MS } else { 360 };
            let result = if screen == Screen::Village {
                assert_eq!(initial, Step::Pinch);
                nav.advance(tapped_at, screen)
            } else {
                initial
            };
            assert_eq!(result, first);
            assert_eq!(nav.advance(tapped_at + duration - 1, screen), Step::Wait);
            assert_eq!(nav.advance(tapped_at + duration, screen), timeout);
            assert_eq!(nav.advance(tapped_at + duration + 1, screen), Step::Wait);
        }
    }

    #[test]
    fn accepts_an_existing_preview_and_pauses_on_unknown_screens() {
        let mut nav = Navigation::default();
        assert_eq!(stable(&mut nav, 0, Screen::Preview), Step::PreviewReady);
        let mut nav = Navigation::default();
        assert_eq!(stable(&mut nav, 0, Screen::Unknown), Step::Wait);
        assert_eq!(nav.advance(UNKNOWN_TIMEOUT_MS, Screen::Unknown), Step::Unknown);
    }
}
