use crate::{digits, image, Frame, Rect};
use crate::image::Mapping;

const DIGIT_SAMPLES: &[u8] = include_bytes!("../calibration/s21-vi/loot-digits.bin");
use crate::cards;
use jni::objects::{JByteArray, JByteBuffer, JClass, JIntArray};
use jni::sys::{jbyteArray, jint, jintArray};
use jni::JNIEnv;
use std::ptr::null_mut;

#[no_mangle]
pub extern "system" fn Java_io_github_lootfinder_Native_samePortrait(
    env: JNIEnv,
    _class: JClass,
    model: JByteArray,
    sample: JByteArray,
    hero: jni::sys::jboolean,
) -> jni::sys::jboolean {
    env.convert_byte_array(&model).ok().zip(env.convert_byte_array(&sample).ok())
        .is_some_and(|(model, sample)| cards::same_portrait(&model, &sample, hero != 0)) as jni::sys::jboolean
}

fn rects<const N: usize>(env: &JNIEnv, array: &JIntArray) -> Option<[Rect; N]> {
    if env.get_array_length(array).ok()? != (N * 4) as i32 {
        return None;
    }
    let mut coords = vec![0; N * 4];
    env.get_int_array_region(array, 0, &mut coords).ok()?;
    if coords.iter().any(|value| *value < 0) {
        return None;
    }
    Some(std::array::from_fn(|i| {
        let entry = &coords[i * 4..i * 4 + 4];
        Rect { x: entry[0] as usize, y: entry[1] as usize, w: entry[2] as usize, h: entry[3] as usize }
    }))
}

fn frame<'buffer>(
    env: &JNIEnv,
    rgba: &'buffer JByteBuffer,
    width: jint,
    height: jint,
    stride: jint,
) -> Option<Frame<'buffer>> {
    let address = env.get_direct_buffer_address(rgba).ok()?;
    let len = env.get_direct_buffer_capacity(rgba).ok()?;
    if address.is_null() || len > isize::MAX as usize {
        return None;
    }
    // Kotlin owns the buffer for this synchronous call and doesn't mutate it while Rust reads.
    let pixels = unsafe { std::slice::from_raw_parts(address, len) };
    Frame::new(pixels, width.try_into().ok()?, height.try_into().ok()?, stride.try_into().ok()?)
}

#[no_mangle]
pub extern "system" fn Java_io_github_lootfinder_Native_train(
    env: JNIEnv,
    _class: JClass,
    rgba: JByteBuffer,
    width: jint,
    height: jint,
    stride: jint,
    bounds: JIntArray,
    answer: JByteArray,
) -> jbyteArray {
    (|| {
        let frame = frame(&env, &rgba, width, height, stride)?;
        let [rect] = rects(&env, &bounds)?;
        let labels = env.convert_byte_array(&answer).ok()?;
        let data = digits::label(&frame, rect, &labels)?;
        Some(env.byte_array_from_slice(&data).ok()?.into_raw())
    })().unwrap_or(null_mut())
}

#[no_mangle]
pub extern "system" fn Java_io_github_lootfinder_Native_buttonModel(
    env: JNIEnv,
    _class: JClass,
    rgba: JByteBuffer,
    width: jint,
    height: jint,
    stride: jint,
    bounds: JIntArray,
) -> jbyteArray {
    (|| {
        let frame = frame(&env, &rgba, width, height, stride)?;
        let [rect] = rects(&env, &bounds)?;
        let data = image::button_signature(&frame, rect)?;
        Some(env.byte_array_from_slice(&data).ok()?.into_raw())
    })().unwrap_or(null_mut())
}

#[no_mangle]
pub extern "system" fn Java_io_github_lootfinder_Native_troopBounds(
    env: JNIEnv,
    _class: JClass,
    rgba: JByteBuffer,
    width: jint,
    height: jint,
    stride: jint,
    x: jint,
    y: jint,
    card_bounds: JIntArray,
) -> jintArray {
    (|| {
        let frame = frame(&env, &rgba, width, height, stride)?;
        let [area] = rects(&env, &card_bounds)?;
        let rect = if let Some(mapping) = Mapping::cards(&frame, area) {
            let (x, y) = mapping.from_source(x, y);
            mapping.rect_to_source(cards::bounds_at(&mapping.view(&frame), x, y)?)
        } else if frame.size() == (2400, 1080) {
            cards::bounds_at(&frame, x.try_into().ok()?, y.try_into().ok()?)?
        } else {
            return None;
        };
        let result = env.new_int_array(4).ok()?;
        env.set_int_array_region(&result, 0, &[rect.x as i32, rect.y as i32, rect.w as i32, rect.h as i32]).ok()?;
        Some(result.into_raw())
    })().unwrap_or(null_mut())
}

#[no_mangle]
pub extern "system" fn Java_io_github_lootfinder_Native_refineCard(
    env: JNIEnv,
    _class: JClass,
    rgba: JByteBuffer,
    width: jint,
    height: jint,
    stride: jint,
    bounds: JIntArray,
) -> jintArray {
    (|| {
        let frame = frame(&env, &rgba, width, height, stride)?;
        let [rough] = rects(&env, &bounds)?;
        let card = cards::refine_card(&frame, rough)?;
        let result = env.new_int_array(4).ok()?;
        env.set_int_array_region(&result, 0, &[card.x as i32, card.y as i32, card.w as i32, card.h as i32]).ok()?;
        Some(result.into_raw())
    })().unwrap_or(null_mut())
}

#[no_mangle]
pub extern "system" fn Java_io_github_lootfinder_Native_findSample(
    env: JNIEnv,
    _class: JClass,
    rgba: JByteBuffer,
    width: jint,
    height: jint,
    stride: jint,
    bounds: JIntArray,
    card_bounds: JIntArray,
    signature: JByteArray,
    kind: jint,
) -> jintArray {
    (|| {
        let frame = frame(&env, &rgba, width, height, stride)?;
        let [area] = rects(&env, &bounds)?;
        let model = env.convert_byte_array(&signature).ok()?;
        if model.len() != image::BUTTON_BYTES {
            return None;
        }
        let found = match kind {
            0 => crate::screens::matches_marker(&frame, area, &model).then_some(area)?,
            1 => image::matching_button(&model, &image::button_signature(&frame, area)?).then_some(area)?,
            2 => crate::screens::find_return_area(&frame, area, &model)?,
            _ => {
                let [card] = rects(&env, &card_bounds)?;
                let mapping = Mapping::cards(&frame, card)?;
                let (near_x, _) = mapping.from_source(area.x as i32, area.y as i32);
                mapping.rect_to_source(cards::calibration_card(&mapping.view(&frame), kind, &model, near_x)?)
            }
        };
        let result = env.new_int_array(4).ok()?;
        env.set_int_array_region(&result, 0, &[found.x as i32, found.y as i32, found.w as i32, found.h as i32]).ok()?;
        Some(result.into_raw())
    })().unwrap_or(null_mut())
}

#[no_mangle]
pub extern "system" fn Java_io_github_lootfinder_Native_defaultHero(
    env: JNIEnv,
    _class: JClass,
    index: jint,
) -> jbyteArray {
    (|| {
        let model = cards::DEFAULT_HEROES.get(usize::try_from(index).ok()?)?;
        Some(env.byte_array_from_slice(*model).ok()?.into_raw())
    })().unwrap_or(null_mut())
}

#[no_mangle]
pub extern "system" fn Java_io_github_lootfinder_Native_sceneSignature(
    env: JNIEnv, _class: JClass, rgba: JByteBuffer, width: jint, height: jint, stride: jint, bounds: JIntArray,
) -> jbyteArray {
    (|| {
        let frame = frame(&env,&rgba,width,height,stride)?;
        let [rect] = rects(&env,&bounds)?;
        let signature = image::scene_signature(&frame,rect)?;
        Some(env.byte_array_from_slice(&signature).ok()?.into_raw())
    })().unwrap_or(null_mut())
}

#[no_mangle]
pub extern "system" fn Java_io_github_lootfinder_Native_compareScenes(
    env: JNIEnv, _class: JClass, before: JByteArray, after: JByteArray,
) -> jint {
    let Ok(a)=env.convert_byte_array(&before) else {return 0};
    let Ok(b)=env.convert_byte_array(&after) else {return 0};
    if image::stable_scene(&a,&b) {1} else if image::different_scene(&a,&b) {2} else {0}
}

#[no_mangle]
pub extern "system" fn Java_io_github_lootfinder_Native_readLoot(
    env: JNIEnv, _class: JClass, rgba: JByteBuffer, width: jint, height: jint,
    stride: jint, bounds: JIntArray, samples: JByteArray,
) -> jintArray {
    (|| {
        let frame = frame(&env, &rgba, width, height, stride)?;
        let areas: [Rect; 3] = rects(&env, &bounds)?;
        let mut samples = env.convert_byte_array(&samples).ok()?;
        samples.extend_from_slice(DIGIT_SAMPLES);
        let values = areas.map(|r| digits::loot_value(&frame, r, &samples).unwrap_or(-1));
        let result = env.new_int_array(3).ok()?;
        env.set_int_array_region(&result, 0, &values).ok()?;
        Some(result.into_raw())
    })().unwrap_or(null_mut())
}

#[no_mangle]
pub extern "system" fn Java_io_github_lootfinder_Native_readSlot(
    env: JNIEnv, _class: JClass, rgba: JByteBuffer, width: jint, height: jint,
    stride: jint, card_bounds: JIntArray, x: jint, model: JByteArray, kind: jint, samples: JByteArray,
) -> jintArray {
    (|| {
        let frame = frame(&env, &rgba, width, height, stride)?;
        let [area] = rects(&env, &card_bounds)?;
        let mapping = Mapping::cards(&frame, area)?;
        let view = mapping.view(&frame);
        let (cx, _) = mapping.from_source(x, area.y as i32);
        let left = usize::try_from(cx.checked_sub(67)?).ok()?;
        if left + 150 >= view.size().0 { return None; }
        let model = env.convert_byte_array(&model).ok()?;
        if model.len() != image::BUTTON_BYTES { return None; }
        let mut samples = env.convert_byte_array(&samples).ok()?;
        samples.extend_from_slice(DIGIT_SAMPLES);
        let values = cards::observe_fixed(&view, &model, left, kind, &samples);
        let result = env.new_int_array(values.len() as i32).ok()?;
        env.set_int_array_region(&result, 0, &values).ok()?;
        Some(result.into_raw())
    })().unwrap_or(null_mut())
}
