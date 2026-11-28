use crate::image::Frame;

pub(super) type Point = (i32, i32);
pub(super) type Route = [Point; 2];

fn grass([r, g, b]: [u8; 3], dim: bool) -> bool {
    let (light, blue_gap) = if dim { (77, 32) } else { (93, 41) };
    g >= light && g >= r.saturating_add(8) && g >= b.saturating_add(blue_gap)
}

fn red_edge(frame: &Frame, x: usize, y: usize, dim: bool) -> bool {
    let [r, g, b] = frame.rgb(x, y);
    let inner_grass = |dy| {
        let [r, g, b] = frame.rgb(x, y - dy);
        let (light, blue_gap) = if dim { (76, 30) } else { (95, 47) };
        g >= light && g.saturating_add(16) >= r && g >= b.saturating_add(blue_gap)
    };
    let red = if dim {
        r >= 125 && g >= 48 && b <= 68 && r >= g.saturating_add(46) && r >= b.saturating_add(73)
    } else {
        r >= 120 && g >= 69 && b < 100 && r >= g.saturating_add(19) && r >= b.saturating_add(65)
    };
    red && (grass(frame.rgb(x, y + 12), dim) || grass(frame.rgb(x, y + 20), dim)) &&
        (inner_grass(10) || inner_grass(16))
}

pub(super) fn find(frame: &Frame) -> Option<Route> {
    if frame.size() != (2400, 1080) {
        return None;
    }
    find_with_light(frame, false).or_else(|| find_with_light(frame, true))
}

fn find_with_light(frame: &Frame, dim: bool) -> Option<Route> {
    const LEFT: usize = 1030;
    const RIGHT: usize = 2110;
    const TOP: usize = 165;
    const BOTTOM: usize = 828;
    const STRIDE: usize = 4;
    const BINS: usize = 430;
    let mut samples = Vec::new();
    for x in (LEFT..RIGHT).step_by(STRIDE) {
        for y in (TOP..BOTTOM).step_by(2) {
            if red_edge(frame, x, y, dim) {
                samples.push((x, y));
            }
        }
    }

    let mut best = None;
    let mut best_len = 0;
    // The lower-right edge follows the upward-right axis of the isometric grid.
    for slope in [72, 74, 75, 76, 77, 79] {
        let mut votes = [0u32; BINS];
        let bin_at = |x, y| (y + slope * (x - LEFT) / 100) / 4;
        for &(x, y) in &samples {
            votes[bin_at(x, y)] += 1;
        }
        let mut ranked: Vec<_> = (1..BINS - 1).collect();
        ranked.sort_unstable_by_key(|&bin| std::cmp::Reverse(votes[bin - 1] + votes[bin] + votes[bin + 1]));
        for bin in ranked.into_iter().take(9) {
            let mut columns = [false; (RIGHT - LEFT) / STRIDE];
            for &(x, y) in &samples {
                if bin_at(x, y).abs_diff(bin) <= 1 {
                    columns[(x - LEFT) / STRIDE] = true;
                }
            }
            let y_at = |x| 4 * bin as i32 + 2 - slope as i32 * (x - LEFT as i32) / 100;
            let mut first = 0;
            let mut last = 0;
            let mut support = 0;
            for (index, seen) in columns.into_iter().enumerate() {
                if !seen {
                    continue;
                }
                if support == 0 || index - last > 7 {
                    first = index;
                    support = 0;
                }
                last = index;
                support += 1;
                let len = STRIDE * (last - first);
                if len < (if dim { 184 } else { 216 }) || len <= best_len || support * 4 < (last - first + 1) * 3 {
                    continue;
                }
                let x0 = (LEFT + first * STRIDE) as i32 + 16;
                let x1 = (LEFT + last * STRIDE) as i32 - 16;
                for offset in [36, 48, 60] {
                    let route = [(x0 + offset * 3 / 4, y_at(x0) + offset),
                        (x1 + offset * 3 / 4, y_at(x1) + offset)];
                    if valid_ground(frame, route, dim) {
                        best = Some(route);
                        best_len = len;
                        break;
                    }
                }
            }
        }
    }
    best
}

fn along(route: Route, n: i32, steps: i32) -> Point {
    let [(x0, y0), (x1, y1)] = route;
    (x0 + (x1 - x0) * n / steps, y0 + (y1 - y0) * n / steps)
}

fn valid_ground(frame: &Frame, route: Route, dim: bool) -> bool {
    let mut greens = 0;
    for i in 0..=40 {
        let (x, y) = along(route, i, 40);
        if !(1040..2190).contains(&x) || !(150..855).contains(&y) ||
            (x >= 1900 && y <= 246) || (x >= 2010 && y >= 687)
        {
            return false;
        }
        let green = [-5, 0, 5].into_iter()
            .filter(|dy| grass(frame.rgb(x as usize, (y + dy) as usize), dim)).count() >= 2;
        if !green && (i == 0 || i == 40) {
            return false;
        }
        greens += usize::from(green);
    }
    greens >= 37
}

pub(super) fn ground(frame: &Frame, route: Route) -> [[u8; 3]; 8] {
    std::array::from_fn(|i| {
        let (x, y) = along(route, i as i32 + 1, 9);
        frame.rgb((x + 9) as usize, (y + 12) as usize)
    })
}
