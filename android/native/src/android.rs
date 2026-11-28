use crate::{digits, image, Finder, Frame, Profile, Rect};
use crate::navigation::{Navigation, Step};
use jni::objects::{JByteArray, JByteBuffer, JClass, JIntArray};
use jni::sys::{jbyteArray, jint, jintArray, jlong};
use jni::JNIEnv;
use std::ptr::null_mut;

struct Session {
    finder: Finder,
    profile: Profile,
    navigation: Option<Navigation>,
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
pub extern "system" fn Java_io_github_lootfinder_Native_create(
    env: JNIEnv,
    _class: JClass,
    bounds: JIntArray,
    button_bytes: JByteArray,
    digit_bytes: JByteArray,
    limits: JIntArray,
) -> jlong {
    (|| {
        let [gold, elixir, dark, button, scene] = rects(&env, &bounds)?;
        let button_model = env.convert_byte_array(&button_bytes).ok()?;
        let digits = env.convert_byte_array(&digit_bytes).ok()?;
        let mut thresholds = [0; 3];
        env.get_int_array_region(limits, 0, &mut thresholds).ok()?;
        let mut covered = [false; 10];
        let records = digits.chunks_exact(digits::RECORD_BYTES);
        if !records.remainder().is_empty() || button_model.len() != image::BUTTON_BYTES {
            return None;
        }
        for sample in records {
            *covered.get_mut(sample[0] as usize)? = true;
        }
        if !covered.iter().all(|digit| *digit) {
            return None;
        }
        let profile = Profile { loot: [gold, elixir, dark], button, scene, button_model, digits };
        Some(Box::into_raw(Box::new(Session {
            finder: Finder::new(thresholds),
            profile,
            navigation: Some(Navigation::default()),
        })) as jlong)
    })().unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_io_github_lootfinder_Native_step(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    rgba: JByteBuffer,
    width: jint,
    height: jint,
    stride: jint,
    timestamp: jlong,
) -> jintArray {
    (|| {
        let frame = frame(&env, &rgba, width, height, stride)?;
        // The session is created, stepped and disposed on the same Kotlin worker.
        let session = unsafe { (handle as *mut Session).as_mut() }?;
        let (action, loot) = if let Some(navigation) = session.navigation.as_mut() {
            let signature = image::button_signature(&frame, session.profile.button)?;
            let next_visible = image::matching_button(&session.profile.button_model, &signature);
            let step = navigation.step(timestamp, &frame, next_visible);
            if step == Step::PreviewReady {
                session.navigation = None;
            }
            (step as i32, None)
        } else {
            let observation = session.profile.observe(&frame, session.finder.pending.is_none())?;
            let (action, loot) = session.finder.advance(timestamp, observation);
            (action as i32, loot)
        };
        let [gold, elixir, dark] = loot.unwrap_or([-1; 3]);
        let result = env.new_int_array(4).ok()?;
        env.set_int_array_region(&result, 0, &[action, gold, elixir, dark]).ok()?;
        Some(result.into_raw())
    })().unwrap_or(null_mut())
}

#[no_mangle]
pub extern "system" fn Java_io_github_lootfinder_Native_dispose(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    if handle != 0 {
        // Ownership returns to this call exactly once, after all calls to step have finished.
        unsafe { drop(Box::from_raw(handle as *mut Session)) };
    }
}
