use super::Command;

const RESULT_TIMEOUT: i64 = 180_000;
const VILLAGE_TIMEOUT: i64 = 45_000;

#[derive(Default)]
pub(super) struct BattleResult {
    deadline: Option<i64>,
    return_sent: bool,
    stable: u8,
    button_y: Option<i32>,
    stopped: bool,
}

impl BattleResult {
    pub(super) fn wait(&mut self, at: i64) {
        self.deadline.get_or_insert(at + RESULT_TIMEOUT);
    }

    pub(super) fn returning(&self) -> bool { self.return_sent }

    pub(super) fn observe(&mut self, at: i64, button: Option<(i32, i32)>, village: bool) -> Option<Command> {
        let simple = |code| Some([code, 0, 0, 0, 0, 0]);
        if self.stopped { return simple(0); }
        if self.deadline.is_some_and(|end| at >= end) {
            self.stopped = true;
            return simple(if self.return_sent { 39 } else { 38 });
        }
        if self.return_sent {
            self.stable = if village { self.stable.saturating_add(1) } else { 0 };
            if self.stable >= 3 {
                self.stopped = true;
                return simple(37);
            }
            return simple(0);
        }
        if let Some((x, y)) = button {
            self.stable = if self.button_y.is_some_and(|old| old.abs_diff(y) <= 6) {
                self.stable.saturating_add(1)
            } else { 1 };
            self.button_y = Some(y);
            if self.stable >= 3 {
                self.return_sent = true;
                self.stable = 0;
                self.deadline = Some(at + VILLAGE_TIMEOUT);
                return Some([36, x, y, 0, 0, 0]);
            }
            return simple(0);
        }
        self.button_y = None;
        self.stable = 0;
        self.deadline.map(|_| [0; 6])
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn taps_once_on_stable_button_and_requires_stable_home() {
        let mut end = BattleResult::default();
        let button = Some((1200, 930));
        assert!(end.observe(0, None, false).is_none());
        end.wait(100);
        assert_eq!(end.observe(150_000, button, false).unwrap()[0], 0);
        assert_eq!(end.observe(150_180, None, false).unwrap()[0], 0);
        for t in [179_000, 179_180] { assert_eq!(end.observe(t, button, false).unwrap()[0], 0); }
        assert_eq!(end.observe(179_360, button, false).unwrap(), [36, 1200, 930, 0, 0, 0]);
        assert_eq!(end.observe(182_000, button, false).unwrap()[0], 0);
        for (t, village) in [(182_200,true),(182_400,false),(182_600,true),(182_800,true)] {
            assert_eq!(end.observe(t, None, village).unwrap()[0], 0);
        }
        assert_eq!(end.observe(183_000, None, true).unwrap()[0], 37);
        assert_eq!(end.observe(183_180, None, true).unwrap()[0], 0);
    }

    #[test]
    fn both_deadlines_stop_without_an_extra_tap() {
        let mut end = BattleResult::default();
        end.wait(1000);
        assert_eq!(end.observe(180_999, None, false).unwrap()[0], 0);
        assert_eq!(end.observe(181_000, None, false).unwrap()[0], 38);
        let mut end = BattleResult::default();
        for t in [0, 180, 360] { end.observe(t, Some((1200, 930)), false); }
        assert_eq!(end.observe(45_360, Some((1200, 930)), false).unwrap()[0], 39);
    }
}
