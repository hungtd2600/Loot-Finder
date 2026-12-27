use crate::{digits, image, Frame, Rect};
use crate::image::Mapping;

const DIGIT_SAMPLES: &[u8] = include_bytes!("../calibration/s21-vi/loot-digits.bin");

use jni::objects::{JByteArray, JByteBuffer, JClass, JIntArray};
use jni::sys::{jbyteArray, jint, jintArray};
use jni::JNIEnv;
use std::ptr::null_mut;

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
pub extern "system" fn Java_io_github_lootfinder_Native_detectReward(
    env: JNIEnv, _class: JClass, rgba: JByteBuffer, width: jint, height: jint, stride: jint,
) -> jintArray {
    (|| {
        let values = crate::rewards::detect(&frame(&env,&rgba,width,height,stride)?)?;
        let out = env.new_int_array(values.len() as i32).ok()?;
        env.set_int_array_region(&out, 0, &values).ok()?;
        Some(out.into_raw())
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
            3 => {
                let sample = image::button_signature(&frame, area)?;
                let score = image::button_distance(&model, &sample)? * 100 / image::BUTTON_BYTES;
                let caption = score <= 3400 && crate::screens::village_caption(&frame, area);
                let result = env.new_int_array(3).ok()?;
                env.set_int_array_region(&result, 0, &[(crate::screens::matches_battle(&model, &sample) || caption) as i32, score as i32, caption as i32]).ok()?;
                return Some(result.into_raw());
            }
            _ => return None,
        };
        let result = env.new_int_array(4).ok()?;
        env.set_int_array_region(&result, 0, &[found.x as i32, found.y as i32, found.w as i32, found.h as i32]).ok()?;
        Some(result.into_raw())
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
