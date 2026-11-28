mod boundary;
mod troops;
mod result;

pub(crate) use troops::{bounds_at, same_portrait};
use crate::{digits, image::Frame};
use boundary::Route;
use crate::navigation::{battle_visible, return_button, village_visible};
use result::BattleResult;
use crate::image::BUTTON_BYTES;

pub(crate) const DEFAULT_HEROES: [&[u8; BUTTON_BYTES]; 4] = [
    include_bytes!("../calibration/s21-vi/hero-1.bin"),
    include_bytes!("../calibration/s21-vi/hero-2.bin"),
    include_bytes!("../calibration/s21-vi/hero-3.bin"),
    include_bytes!("../calibration/s21-vi/hero-4.bin"),
];

const BETWEEN_SWIPES_MS: i64 = 1_400;
const MAP_SETTLE_MS: i64 = 2_200;
const BOUNDARY_TIMEOUT_MS: i64 = 5_500;
const OBSERVE_MS: i64 = 4_000;
const TAP_SETTLE: i64 = 450;
const ABILITIES_DELAY_MS: i64 = 3_000;
const DRAG_MS: i64 = 1_650;
const HOLD_MS: i64 = 650;
const DRAG_SETTLE: i64 = HOLD_MS + DRAG_MS + 450;

pub(crate) type Command = [i32; 6];

#[derive(Clone, Copy, PartialEq)]
enum Stage { Up, Left, Find, VerifyHeroes, Select, Tap, Count, ConfirmHero, Ability, ConfirmAbility }

pub(crate) struct Deployment {
    pub(crate) unit: usize,
    result: BattleResult,
    battle_started: bool,
    pub(crate) engaged: bool,
    pub(crate) portraits: Vec<(usize, crate::Rect)>,
    stage: Stage,
    ready_at: i64,
    until: i64,
    retried_camera: bool,
    route: Option<Route>,
    candidate_route: Option<Route>,
    verified_slots: Option<[usize; 4]>,
    hero_candidates: [Option<usize>; 4],
    hero_reported: [bool; 4],
    selected_left: Option<usize>,
    terrain: Option<[[u8; 3]; 8]>,
    observation: Option<((usize, i32), u8)>,
    count: Option<i32>,
    reverse: bool,
    stalled: bool,
}

impl Deployment {
    pub(crate) fn new(at: i64) -> Self {
        Self {
            unit: 0, result: BattleResult::default(), battle_started: false,
            engaged: false, portraits: Vec::new(),
            stage: Stage::Up, ready_at: at, until: at + OBSERVE_MS, retried_camera: false,
            route: None, candidate_route: None, verified_slots: None,
            hero_candidates: [None; 4], hero_reported: [false; 4],
            selected_left: None, terrain: None, observation: None,
            count: None, reverse: false, stalled: false,
        }
    }

    fn wait_after(&mut self, stage: Stage, at: i64, delay: i64) {
        self.stage = stage;
        self.ready_at = at + delay;
        self.until = self.ready_at + OBSERVE_MS;
        self.observation = None;
    }

    pub(crate) fn wait_for_result(&mut self, at: i64) {
        self.result.wait(at);
    }

    fn wait_for_map(&mut self, at: i64) {
        self.wait_after(Stage::Find, at, MAP_SETTLE_MS);
        self.until = self.ready_at + BOUNDARY_TIMEOUT_MS;
        self.candidate_route = None;
    }

    fn advance_unit(&mut self, at: i64, total: usize, code: i32) -> Command {
        self.unit += 1;
        if self.unit == total {
            self.result.wait(at);
            return [35, 0, 0, 0, 0, 0];
        }
        self.selected_left = None;
        self.count = None;
        self.reverse = false;
        self.stalled = false;
        self.wait_after(Stage::Select, at, 180);
        [code, 0, 0, 0, 0, 0]
    }

    fn observe_ability(&mut self, frame: &Frame, at: i64, troop_count: usize) -> Command {
        let index = self.unit - troop_count;
        let left = self.verified_slots.unwrap()[index];
        let spent = troops::ability_spent(frame, left);
        let ready = self.stage == Stage::Ability && troops::hero_deployed(frame, left);
        let state = if spent { 1 } else if ready { 2 } else { 0 };
        let key = (left, state);
        let repeated = self.observation.filter(|(prior, _)| *prior == key)
            .map_or(1, |(_, repeated)| repeated.saturating_add(1));
        self.observation = Some((key, repeated));
        if state == 1 && repeated >= 2 {
            if index == 3 {
                self.result.wait(at);
                return [35, 0, 0, 0, 0, 0];
            }
            self.unit += 1;
            self.wait_after(Stage::Ability, at, 180);
            return [46, 0, 0, 0, 0, 0];
        }
        if state == 2 && repeated >= 2 {
            self.wait_after(Stage::ConfirmAbility, at, TAP_SETTLE);
            return [45, left as i32 + 67, 980, 0, 0, 0];
        }
        [if at >= self.until { 47 } else { 0 }, 0, 0, 0, 0, 0]
    }

    pub(crate) fn step(&mut self, frame: &Frame, at: i64, preview: bool, models: &[u8], heroes: &[u8], digits: &[u8]) -> Command {
        self.portraits.clear();
        let simple = |code| [code, 0, 0, 0, 0, 0];
        if frame.size() != (2400, 1080) {
            return simple(31);
        }
        let active = self.battle_started && !preview && battle_visible(frame);
        self.engaged |= active;
        let returning = self.result.returning();
        let button = if returning { None } else { return_button(frame) };
        if let Some(command) = self.result.observe(at, button, returning && village_visible(frame)) {
            return command;
        }
        if at < self.ready_at {
            return simple(0);
        }
        if !preview && !active {
            self.observation = None;
            return simple(if at >= self.until { 31 } else { 0 });
        }
        match self.stage {
            Stage::Up => {
                self.wait_after(Stage::Left, at, BETWEEN_SWIPES_MS);
                return [20, 1330, 710, 1330, 275, 0];
            }
            Stage::Left => {
                self.wait_for_map(at);
                return [21, 1830, 525, 850, 525, 0];
            }
            Stage::Find => {
                let current = boundary::find(frame);
                let previous = std::mem::replace(&mut self.candidate_route, current);
                if let Some((route, _)) = current.zip(previous).filter(|(a,b)| {
                    a.iter().zip(b).all(|((ax, ay), (bx, by))| ax.abs_diff(*bx) <= 32 && ay.abs_diff(*by) <= 28)
                }) {
                    self.route = Some(route);
                    let stage = if heroes.is_empty() { Stage::Select } else { Stage::VerifyHeroes };
                    self.wait_after(stage, at, 0);
                } else if at >= self.until {
                    if self.retried_camera {
                        return simple(27);
                    }
                    self.retried_camera = true;
                    self.wait_for_map(at);
                    return [22, 1660, 645, 1430, 455, 0];
                }
                return simple(0);
            }
            Stage::VerifyHeroes => {
                let mut slots = [None::<usize>; 4];
                for (index, model) in heroes.chunks_exact(BUTTON_BYTES).enumerate() {
                    let slot = troops::lookup(frame, model, true).ok()
                        .filter(|(card, gray)| {
                            !gray && !troops::hero_deployed(frame, card.left) &&
                                digits::troop_count(frame, card.counter(), digits, false).is_none() &&
                                !slots[..index].iter().flatten().any(|&left| left.abs_diff(card.left) < 100)
                        });
                    slots[index] = slot.map(|(card, _)| card.left);
                    if let Some((card, _)) = slot {
                        if self.hero_candidates[index] == Some(card.left) && !self.hero_reported[index] {
                            self.hero_reported[index] = true;
                            self.portraits.push((models.len() / BUTTON_BYTES + index, card.portrait()));
                        }
                    }
                }
                let missing = slots.iter().position(Option::is_none);
                if missing.is_none() && self.hero_candidates == slots {
                    self.verified_slots = Some(slots.map(Option::unwrap));
                    self.wait_after(Stage::Select, at, 0);
                    return simple(43);
                }
                self.hero_candidates = slots;
                return if at >= self.until {
                    [42, missing.map_or(-1, |i| i as i32), 0, 0, 0, 0]
                } else { simple(0) };
            }
            _ => {}
        }
        let troop_count = models.len() / BUTTON_BYTES;
        let total = troop_count + heroes.len() / BUTTON_BYTES;
        if matches!(self.stage, Stage::Ability | Stage::ConfirmAbility) {
            return self.observe_ability(frame, at, troop_count);
        }
        let route = self.route.unwrap();
        let hero = self.unit >= troop_count;
        let (models, index) = if hero { (heroes, self.unit - troop_count) } else { (models, self.unit) };
        let model = &models[index * BUTTON_BYTES..(index + 1) * BUTTON_BYTES];
        let terrain = boundary::ground(frame, route);
        if self.terrain.is_some_and(|reference| {
            reference.iter().zip(terrain).filter(|(a, b)| {
                a.iter().zip(b).map(|(x, y)| u32::from(x.abs_diff(*y))).sum::<u32>() <= 95
            }).count() < 5
        }) {
            return simple(if at >= self.until { 31 } else { 0 });
        }
        // A deployed hero's card becomes an ability button. Never reselect it.
        if self.stage == Stage::ConfirmHero {
            let left = self.selected_left.unwrap();
            let key = (left, 1);
            if !(troops::hero_deployed(frame, left) || troops::ability_spent(frame, left)) {
                self.observation = None;
            } else if self.observation.is_none() {
                self.observation = Some((key, 1));
            } else {
                self.verified_slots.as_mut().unwrap()[self.unit - troop_count] = left;
                if self.unit + 1 == total {
                    self.unit = troop_count;
                    self.wait_after(Stage::Ability, at, ABILITIES_DELAY_MS);
                    return simple(44);
                }
                return self.advance_unit(at, total, 34);
            }
            return simple(if at >= self.until { 40 } else { 0 });
        }
        let lookup = match self.selected_left {
            Some(left) => troops::track(frame, model, left, hero).ok_or(troops::LookupError::Uncertain),
            None => troops::lookup(frame, model, hero),
        };
        let (card, gray) = match lookup {
            Ok(found) => found,
            Err(troops::LookupError::Absent) if at >= self.until && self.unit > 0 && !hero && self.stage == Stage::Select => {
                return self.advance_unit(at, total, 41);
            }
            Err(_) => {
                self.observation = None;
                return simple(if at >= self.until { 28 } else { 0 });
            }
        };
        let count = if hero {
            Some(i32::from(!gray && !troops::hero_deployed(frame, card.left)))
        } else { digits::troop_count(frame, card.current_counter(frame), digits, gray) };
        let Some(count) = count else {
            self.observation = None;
            return simple(if at >= self.until { 29 } else { 0 });
        };
        let key = (self.selected_left.unwrap_or(card.left), count);
        let repeated = self.observation.filter(|(prior, _)| *prior == key)
            .map_or(1, |(_, repeated)| repeated.saturating_add(1));
        self.observation = Some((key, repeated));
        if repeated < 2 {
            return simple(if at >= self.until { 29 } else { 0 });
        }
        if count == 0 {
            if hero {
                return simple(if at >= self.until { 40 } else { 0 });
            }
            return self.advance_unit(at, total, 26);
        }
        let [(ax, ay), (bx, by)] = route;
        match self.stage {
            Stage::Select => {
                if !hero && !gray {
                    self.portraits.push((self.unit, card.portrait()));
                }
                self.selected_left = Some(card.left);
                self.terrain.get_or_insert(terrain);
                self.wait_after(Stage::Tap, at, TAP_SETTLE);
                [23, card.left as i32 + 67, 980, 0, 0, count]
            }
            Stage::Tap => {
                self.battle_started = true;
                self.wait_after(if hero { Stage::ConfirmHero } else { Stage::Count }, at, TAP_SETTLE);
                [24, ax, ay, 0, 0, count]
            }
            Stage::Count => {
                match self.count {
                    Some(last) if count > last => return simple(29),
                    Some(last) if count == last && self.stalled => return simple(30),
                    _ => {}
                }
                self.stalled = self.count == Some(count);
                self.count = Some(count);
                let command = if self.reverse { [25, bx, by, ax, ay, count] } else {
                    [25, ax, ay, bx, by, count]
                };
                self.reverse = !self.reverse;
                self.wait_after(Stage::Count, at, DRAG_SETTLE);
                command
            }
            _ => simple(0),
        }
    }
}
