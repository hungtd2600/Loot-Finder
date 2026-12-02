#[derive(Clone, Copy, Debug)]
pub struct Rect {
    pub x: usize,
    pub y: usize,
    pub w: usize,
    pub h: usize,
}

impl Rect {
    #[cfg(test)]
    pub(crate) const EMPTY: Self = Self { x: 0, y: 0, w: 0, h: 0 };
}

pub struct Frame<'a> {
    pixels: &'a [u8],
    width: usize,
    height: usize,
    stride: usize,
    #[cfg(any(target_os = "android", test))]
    mapping: Option<Mapping>,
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
            #[cfg(any(target_os = "android", test))]
            mapping: None,
        })
    }

    pub fn contains(&self, rect: Rect) -> bool {
        rect.w > 0
            && rect.h > 0
            && rect.x.checked_add(rect.w).is_some_and(|end| end <= self.width)
            && rect.y.checked_add(rect.h).is_some_and(|end| end <= self.height)
    }

    pub fn size(&self) -> (usize, usize) {
        (self.width, self.height)
    }

    pub fn rgb(&self, x: usize, y: usize) -> [u8; 3] {
        #[cfg(any(target_os = "android", test))]
        let (x, y) = if let Some(mapping) = self.mapping {
            let (x, y) = mapping.to_source(x as i32, y as i32);
            if x < 0 || y < 0 || x as usize >= mapping.source_width || y as usize >= mapping.source_height {
                return [0; 3];
            }
            (x as usize, y as usize)
        } else {
            (x, y)
        };
        let at = y * self.stride + x * 4;
        [self.pixels[at], self.pixels[at + 1], self.pixels[at + 2]]
    }

    pub fn luma(&self, x: usize, y: usize) -> u8 {
        let [r, g, b] = self.rgb(x, y).map(u32::from);
        ((r * 77 + g * 150 + b * 29) / 256) as u8
    }
}

#[cfg(any(target_os = "android", test))]
#[derive(Clone, Copy)]
pub struct Mapping {
    source_width: usize,
    source_height: usize,
    x_scale: f64,
    y_scale: f64,
    y_offset: f64,
}

#[cfg(any(target_os = "android", test))]
impl Mapping {
    pub fn map(frame: &Frame) -> Self {
        let scale = frame.height as f64 / 1080.0;
        Self { source_width: frame.width, source_height: frame.height, x_scale: scale, y_scale: scale, y_offset: 0.0 }
    }

    pub fn cards(frame: &Frame, card: Rect) -> Option<Self> {
        if !frame.contains(card) || card.w < 24 || card.h < 60 {
            return None;
        }
        let y_scale = card.h as f64 / 178.0;
        Some(Self {
            source_width: frame.width, source_height: frame.height,
            x_scale: card.w as f64 / 135.0, y_scale,
            y_offset: card.y as f64 - 890.0 * y_scale,
        })
    }

    pub fn view<'a>(self, frame: &Frame<'a>) -> Frame<'a> {
        Frame {
            pixels: frame.pixels, stride: frame.stride,
            width: (self.source_width as f64 / self.x_scale).floor() as usize,
            height: 1080, mapping: Some(self),
        }
    }

    pub fn to_source(self, x: i32, y: i32) -> (i32, i32) {
        ((x as f64 * self.x_scale).round() as i32, (y as f64 * self.y_scale + self.y_offset).round() as i32)
    }

    pub fn from_source(self, x: i32, y: i32) -> (usize, usize) {
        ((x as f64 / self.x_scale).round() as usize, ((y as f64 - self.y_offset) / self.y_scale).round() as usize)
    }

    pub fn rect_to_source(self, rect: Rect) -> Rect {
        let (x, y) = self.to_source(rect.x as i32, rect.y as i32);
        let (end_x, end_y) = self.to_source((rect.x + rect.w) as i32, (rect.y + rect.h) as i32);
        let x = x.clamp(0, self.source_width as i32);
        let y = y.clamp(0, self.source_height as i32);
        Rect { x: x as usize, y: y as usize,
            w: (end_x.clamp(x, self.source_width as i32) - x) as usize,
            h: (end_y.clamp(y, self.source_height as i32) - y) as usize }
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
    button_distance(model, current).is_some_and(|distance| distance <= 18 * BUTTON_BYTES)
}

pub fn button_distance(model: &[u8], current: &[u8]) -> Option<usize> {
    if model.len() != BUTTON_BYTES || current.len() != BUTTON_BYTES {
        return None;
    }
    let luma = |rgb: &[u8]| (77 * usize::from(rgb[0]) + 150 * usize::from(rgb[1]) + 29 * usize::from(rgb[2])) / 256;
    let mut error = 0;
    for (a, b) in model.chunks_exact(3).zip(current.chunks_exact(3)) {
        let color = a.iter().zip(b).map(|(x, y)| usize::from(x.abs_diff(*y))).sum::<usize>();
        // Gallery screenshots and MediaProjection may render different saturation.
        error += (color + 3 * luma(a).abs_diff(luma(b))) / 2;
    }
    Some(error)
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn tablet_card_sampling_and_taps_share_the_same_calibrated_coordinates() {
        let width = 2304;
        let height = 1440;
        let stride = width * 4 + 64;
        let mut pixels = vec![0; stride * height];
        let actual = (520, 1350);
        let at = actual.1 * stride + actual.0 * 4;
        pixels[at..at + 4].copy_from_slice(&[12, 103, 214, 255]);
        let frame = Frame::new(&pixels, width, height, stride).unwrap();
        let mapping = Mapping::cards(&frame, Rect { x: 460, y: 1284, w: 108, h: 135 }).unwrap();
        let (x, y) = mapping.from_source(actual.0 as i32, actual.1 as i32);
        assert_eq!(mapping.view(&frame).rgb(x, y), [12, 103, 214]);
        assert_eq!(mapping.to_source(x as i32, y as i32), (520, 1350));
        let map = Mapping::map(&frame);
        assert_eq!(map.view(&frame).size(), (1728, 1080));
        assert_eq!(map.to_source(1000, 600), (1333, 800));
    }
}
