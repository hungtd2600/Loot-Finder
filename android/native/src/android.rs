use crate::{digits, image, Finder, Frame, Profile, Rect};
use crate::navigation::{Navigation, Step};
use crate::deployment::{self, Deployment};
use jni::objects::{JByteArray, JByteBuffer, JClass, JIntArray};
use jni::sys::{jbyteArray, jint, jintArray, jlong};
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
        .is_some_and(|(model, sample)| deployment::same_portrait(&model, &sample, hero != 0)) as jni::sys::jboolean
}

struct Session {
    finder: Finder,
    thresholds: [i32; 3],
    profile: Profile,
    navigation: Option<Navigation>,
    troop: Vec<u8>,
    heroes: Vec<u8>,
    deployment: Option<Deployment>,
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
) -> jintArray {
    (|| {
        let frame = frame(&env, &rgba, width, height, stride)?;
        let rect = deployment::bounds_at(&frame, x.try_into().ok()?, y.try_into().ok()?)?;
        let result = env.new_int_array(4).ok()?;
        env.set_int_array_region(&result, 0, &[rect.x as i32, rect.y as i32, rect.w as i32, rect.h as i32]).ok()?;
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
        let model = deployment::DEFAULT_HEROES.get(usize::try_from(index).ok()?)?;
        Some(env.byte_array_from_slice(*model).ok()?.into_raw())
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
    troop_bytes: JByteArray,
    hero_bytes: JByteArray,
) -> jlong {
    (|| {
        let [gold, elixir, dark, button, scene] = rects(&env, &bounds)?;
        let button_model = env.convert_byte_array(&button_bytes).ok()?;
        let digits = env.convert_byte_array(&digit_bytes).ok()?;
        let mut thresholds = [0; 3];
        env.get_int_array_region(limits, 0, &mut thresholds).ok()?;
        let troop = env.convert_byte_array(&troop_bytes).ok()?;
        let heroes = env.convert_byte_array(&hero_bytes).ok()?;
        if thresholds.iter().zip(crate::THRESHOLD_STEPS).any(|(&limit, step)| limit < 0 || limit % step != 0)
            || troop.len() % image::BUTTON_BYTES != 0 ||
            (!heroes.is_empty() && heroes.len() != 4 * image::BUTTON_BYTES) {
            return None;
        }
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
            thresholds,
            profile,
            navigation: Some(Navigation::default()),
            troop,
            heroes,
            deployment: None,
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
        if session.navigation.is_some() && !session.troop.is_empty() && crate::navigation::return_button(&frame).is_some() {
            let mut deployment = Deployment::new(timestamp);
            deployment.wait_for_result(timestamp);
            session.deployment = Some(deployment);
            session.navigation = None;
        }
        if let Some(deployment) = session.deployment.as_mut() {
            let signature = image::button_signature(&frame, session.profile.button)?;
            let preview = image::matching_button(&session.profile.button_model, &signature);
            let unit = deployment.unit as i32;
            let mut command = deployment.step(&frame, timestamp, preview, &session.troop, &session.heroes, &session.profile.digits);
            if command[0] == 37 {
                command[5] = i32::from(deployment.engaged);
            }
            let mut values = Vec::from(command);
            values.push(unit);
            for &(index, rect) in &deployment.portraits {
                values.extend([index as i32, rect.x as i32, rect.y as i32, rect.w as i32, rect.h as i32]);
            }
            let result = env.new_int_array(values.len() as i32).ok()?;
            env.set_int_array_region(&result, 0, &values).ok()?;
            return Some(result.into_raw());
        }
        let (action, lower_bounds) = if let Some(navigation) = session.navigation.as_mut() {
            let signature = image::button_signature(&frame, session.profile.button)?;
            let next_visible = image::matching_button(&session.profile.button_model, &signature);
            let step = navigation.step(timestamp, &frame, next_visible);
            if step == Step::PreviewReady {
                session.navigation = None;
            }
            (step as i32, None)
        } else {
            let observation = session.profile.observe(&frame, session.finder.pending.is_none())?;
            let (action, lower_bounds) = session.finder.advance(timestamp, observation);
            if action == crate::Action::Match && !session.troop.is_empty() {
                session.deployment = Some(Deployment::new(timestamp));
            }
            (action as i32, lower_bounds)
        };
        let [gold, elixir, dark] = lower_bounds.unwrap_or([-1; 3]);
        let result = env.new_int_array(4).ok()?;
        env.set_int_array_region(&result, 0, &[action, gold, elixir, dark]).ok()?;
        Some(result.into_raw())
    })().unwrap_or(null_mut())
}

#[no_mangle]
pub extern "system" fn Java_io_github_lootfinder_Native_nextBattle(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    // The same worker owns the live session, including transitions between battles.
    if let Some(session) = unsafe { (handle as *mut Session).as_mut() } {
        session.finder = Finder::new(session.thresholds);
        session.navigation = Some(Navigation::default());
        session.deployment = None;
    }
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
