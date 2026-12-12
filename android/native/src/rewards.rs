use crate::image::Frame;

// Reference coordinates on a centred 1040 x 650 canvas. No OCR or frame copy.
struct View<'a> {
    frame: &'a Frame<'a>,
    scale: f32,
    cx: f32,
    cy: f32,
}
impl View<'_> {
    fn x(&self, x: i32) -> usize {
        (self.cx + (x - 520) as f32 * self.scale).round() as usize
    }
    fn y(&self, y: i32) -> usize {
        (self.cy + (y - 325) as f32 * self.scale).round() as usize
    }
    fn rgb(&self, x: i32, y: i32) -> [u8; 3] {
        self.frame.rgb(self.x(x), self.y(y))
    }
    fn red(&self, x: i32, y: i32) -> bool {
        let [r, g, b] = self.rgb(x, y);
        r > 108 && g < 95 && b < 95 && r.saturating_sub(g) > 65
    }
    fn banner(&self, y: i32) -> bool {
        if (-145..=145)
            .step_by(10)
            .filter(|dx| self.red(520 + dx, y - 13))
            .count()
            < 19
        {
            return false;
        }
        let mut white = 0;
        for dy in (-7..=7).step_by(2) {
            for x in (399..643).step_by(3) {
                let [r, g, b] = self.rgb(x, y + dy);
                if r > 210 && g > 200 && b > 148 {
                    white += 1
                }
            }
        }
        white > 110 && white < 465
    }
    fn edge(&self, x: i32, y: i32) -> bool {
        (-7..=7).any(|dy| {
            let [r, g, b] = self.rgb(x, y + dy);
            r > 146 && g > 135 && (b > 150 || r > 192)
        })
    }
    fn thumb(&self, x: i32, y: i32) -> i32 {
        // Sample the raised thumb, palm and fingers, with negative space above the palm.
        let skin = |dx, dy| {
            let [r, g, b] = self.rgb(x + dx, y + dy);
            r > 184 && g > 110 && r.saturating_sub(g) > 12 && g.saturating_sub(b) > 18
        };
        let shape = [
            (3, -15),
            (3, -10),
            (1, -6),
            (-13, 5),
            (-12, 11),
            (-5, 5),
            (4, 4),
            (11, 1),
            (11, 8),
            (7, 14),
            (0, 13),
        ];
        let hits = shape.iter().filter(|&&(a, b)| skin(a, b)).count() as i32;
        let misses = [(-12, -12), (-10, -7), (13, -14), (-23, 9)]
            .iter()
            .filter(|&&(a, b)| skin(a, b))
            .count() as i32;
        (hits * 100 / 11 - misses * 18).max(0)
    }
}

// Layout, mask (-1 opening, 0 three full ribbons, otherwise available bits),
// then x/y/thumb score/item fingerprint per card.
pub(crate) fn detect(frame: &Frame) -> Option<[i32; 14]> {
    let (w, h) = frame.size();
    if w < h || h < 300 {
        return None;
    }
    let base = (w as f32 / 1040.).min(h as f32 / 650.);
    let mut opening = None;
    for factor in [1., 0.96, 1.04, 0.92, 1.08, 0.88, 1.12] {
        let v = View {
            frame,
            scale: base * factor,
            cx: w as f32 / 2.,
            cy: h as f32 / 2.,
        };
        for (layout, header, top, gap) in [(0, 110, 200, 232), (1, 181, 217, 241)] {
            if !v.banner(header) && !v.banner(header + 1) {
                continue;
            }
            let mut out = [0; 14];
            out[0] = layout;
            let mut cards = 0;
            // When every store is full, all three cards stay large. The red
            // ribbons are higher and farther left than on a single shrunken card.
            let all_full = (0..3).all(|i| {
                let x = 522 + (i - 1) * gap;
                [8, 29].iter().all(|dy| {
                    (-94..=-34).step_by(3)
                        .filter(|dx| v.red(x + dx, top + dy)).count() >= 14
                })
            });
            for i in 0..3 {
                let x = 522 + (i as i32 - 1) * gap;
                let y = top + 144;
                let full = all_full || (0..24)
                    .filter(|j| {
                        v.red(x - 78 + j * 2, top + 37)
                            || v.red(x - 78 + j * 2, top + 55)
                            || v.red(x - 78 + j * 2, top + 44)
                            || v.red(x - 78 + j * 2, top + 49)
                            || v.red(x - 78 + j * 2, top + 20)
                    })
                    .count()
                    > 12;
                let border = (-70..=70)
                    .step_by(7)
                    .filter(|dx| v.edge(x + dx, top))
                    .count()
                    >= 16;
                if border || full {
                    cards += 1
                }
                if border && !full {
                    out[1] |= 1 << i
                }
                let k = 2 + i * 4;
                out[k] = v.x(x) as i32;
                out[k + 1] = v.y(y) as i32;
                for dx in (-6..=6).step_by(2) {
                    for dy in (-6..=6).step_by(2) {
                        out[k + 2] = out[k + 2].max(v.thumb(x + 65 + dx, top + 31 + dy));
                    }
                }
                let mut bits = 0;
                for j in 0..12 {
                    let [r, g, b] = v.rgb(x - 22 + (j % 4) * 15, y - 54 + (j / 4) * 17);
                    bits = bits * 4
                        + if r > g && r > b {
                            1
                        } else if b > g && b > r {
                            2
                        } else if g > r && g > b {
                            3
                        } else {
                            0
                        };
                }
                out[k + 3] = bits;
            }
            if cards == 3 {
                return Some(out);
            }
            // The ribbon appears before the cards. Block gestures but never
            // offer a selectable slot until all three cards have settled.
            out[1] = -1;
            opening.get_or_insert(out);
        }
    }
    opening
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn empty_screen() {
        let pixels = vec![0; 1040 * 650 * 4];
        assert!(detect(&Frame::new(&pixels, 1040, 650, 4160).unwrap()).is_none())
    }
    #[test]
    #[ignore = "requires the three-full-cards screenshot in REWARD_DIR"]
    fn all_full_cards() {
        let path = std::path::PathBuf::from(std::env::var("REWARD_DIR").unwrap())
            .join("reward-full.rgba");
        let b = std::fs::read(path).unwrap();
        let board = detect(&Frame::new(&b,2304,1440,9216).unwrap()).unwrap();
        assert_eq!((board[0],board[1]),(1,0));
        assert!((1040..1260).contains(&board[6]) && (650..940).contains(&board[7]));
    }
    #[test]
    #[ignore = "requires private tablet RGBA screenshots in REWARD_DIR"]
    fn tablet() {
        for i in 0..4 {
            let mut b = std::fs::read(
                std::path::PathBuf::from(std::env::var("REWARD_DIR").unwrap())
                    .join(format!("reward{i}.rgba")),
            )
            .unwrap();
            let read = |b: &[u8]| detect(&Frame::new(b, 2304, 1440, 9216).unwrap());
            let r = read(&b);
            println!("{i} {r:?}");
            if i == 3 {
                assert!(r.is_none());
                continue;
            }
            let a = r.unwrap();
            assert_eq!(a[1], if i == 2 { 6 } else { 7 });
            for j in 0..3 {
                assert_eq!(a[4 + j * 4] >= 81, j == if i == 2 { 2 } else { 0 });
            }
            if i == 0 {
                for y in 456..567 {
                    let p = y * 9216 + 730 * 4;
                    b.copy_within(p..p + 110 * 4, p + 514 * 4);
                    b[p..p + 110 * 4].fill(0)
                }
                let m = read(&b).unwrap();
                assert!(m[8] >= 81 && m[4] < 81);
            }
        }
    }
}
