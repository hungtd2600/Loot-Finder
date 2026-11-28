#[derive(Clone, Copy, Debug)]
pub struct Rect {
    pub x: usize,
    pub y: usize,
    pub w: usize,
    pub h: usize,
}

pub struct Frame<'a> {
    pixels: &'a [u8],
    width: usize,
    height: usize,
    stride: usize,
}

impl<'a> Frame<'a> {
    pub fn new(pixels: &'a [u8], width: usize, height: usize, stride: usize) -> Option<Self> {
        let row = width.checked_mul(4)?;
        let end = height.checked_sub(1)?.checked_mul(stride)?.checked_add(row)?;
        (width > 0 && stride >= row && end <= pixels.len()).then_some(Self {
            pixels,
            width,
            height,
            stride,
        })
    }

    pub fn contains(&self, rect: Rect) -> bool {
        rect.w > 0
            && rect.h > 0
            && rect.x.checked_add(rect.w).is_some_and(|end| end <= self.width)
            && rect.y.checked_add(rect.h).is_some_and(|end| end <= self.height)
    }

    #[cfg(any(target_os = "android", test))]
    pub fn size(&self) -> (usize, usize) {
        (self.width, self.height)
    }

    pub fn rgb(&self, x: usize, y: usize) -> [u8; 3] {
        let at = y * self.stride + x * 4;
        [self.pixels[at], self.pixels[at + 1], self.pixels[at + 2]]
    }

    pub fn luma(&self, x: usize, y: usize) -> u8 {
        let [r, g, b] = self.rgb(x, y).map(u32::from);
        ((r * 77 + g * 150 + b * 29) / 256) as u8
    }
}

pub const BUTTON_BYTES: usize = 24 * 12 * 3;
pub const SCENE_BYTES: usize = 12 * 8 * 3;

fn grid(frame: &Frame, rect: Rect, columns: usize, rows: usize) -> Option<Vec<u8>> {
    if !frame.contains(rect) || rect.w < columns || rect.h < rows {
        return None;
    }
    let mut signature = Vec::with_capacity(columns * rows * 3);
    for y in 0..rows {
        for x in 0..columns {
            let mut sum = [0u32; 3];
            for dy in [1, 3, 5, 7] {
                for dx in [1, 3, 5, 7] {
                    let ix = rect.x + (8 * x + dx) * rect.w / (columns * 8);
                    let iy = rect.y + (8 * y + dy) * rect.h / (rows * 8);
                    for (acc, color) in sum.iter_mut().zip(frame.rgb(ix, iy)) {
                        *acc += u32::from(color);
                    }
                }
            }
            signature.extend(sum.map(|channel| (channel / 16) as u8));
        }
    }
    Some(signature)
}

pub fn button_signature(frame: &Frame, rect: Rect) -> Option<Vec<u8>> {
    grid(frame, rect, 24, 12)
}

pub fn scene_signature(frame: &Frame, rect: Rect) -> Option<Vec<u8>> {
    grid(frame, rect, 12, 8)
}

pub fn matching_button(model: &[u8], current: &[u8]) -> bool {
    let total: usize = model.iter().zip(current).map(|(a, b)| a.abs_diff(*b) as usize).sum();
    model.len() == BUTTON_BYTES && current.len() == BUTTON_BYTES && total <= 18 * BUTTON_BYTES
}

pub fn stable_scene(a: &[u8], b: &[u8]) -> bool {
    scene_distance(a, b).is_some_and(|(total, changed)| total <= 8 * SCENE_BYTES && changed <= 10)
}

pub fn different_scene(a: &[u8], b: &[u8]) -> bool {
    scene_distance(a, b).is_some_and(|(total, changed)| total >= 13 * SCENE_BYTES && changed >= 20)
}

fn scene_distance(a: &[u8], b: &[u8]) -> Option<(usize, usize)> {
    if a.len() != SCENE_BYTES || b.len() != SCENE_BYTES {
        return None;
    }
    let mut total = 0;
    let mut changed = 0;
    for (left, right) in a.chunks_exact(3).zip(b.chunks_exact(3)) {
        let delta = left.iter().zip(right).map(|(x, y)| x.abs_diff(*y) as usize).sum::<usize>();
        total += delta;
        changed += usize::from(delta >= 54);
    }
    Some((total, changed))
}
