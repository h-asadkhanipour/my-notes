//! JNI bridge between the Android app and `notes-core`.
//!
//! The Kotlin side (`app.snotes.NativeVault`) calls the functions below. They hold
//! no rules of their own: everything is done by `api::Session`, which wraps
//! `notes_core::vault::Vault`.
//!
//! Every function returns a string. A leading `O` means success and the rest is the
//! payload; a leading `E` means failure and the rest is the message. A panic is
//! caught and reported as an error instead of crossing the JNI boundary.

use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::{Mutex, MutexGuard, PoisonError};

use jni::objects::{JObject, JString};
use jni::sys::jstring;
use jni::JNIEnv;
use zeroize::Zeroizing;

pub mod api;

use api::Session;

static SESSION: Mutex<Session> = Mutex::new(Session::new());

fn session() -> MutexGuard<'static, Session> {
    SESSION.lock().unwrap_or_else(PoisonError::into_inner)
}

/// Copies a Java string into Rust memory that is wiped when dropped.
fn text(env: &mut JNIEnv<'_>, value: &JString<'_>) -> Result<Zeroizing<String>, String> {
    env.get_string(value)
        .map(|s| Zeroizing::new(String::from(s)))
        .map_err(|e| e.to_string())
}

fn reply(env: &mut JNIEnv<'_>, work: impl FnOnce() -> Result<String, String>) -> jstring {
    let message = match catch_unwind(AssertUnwindSafe(work)) {
        Ok(Ok(payload)) => format!("O{payload}"),
        Ok(Err(error)) => format!("E{error}"),
        Err(_) => "Einternal error".to_owned(),
    };
    env.new_string(message)
        .map_or(std::ptr::null_mut(), JString::into_raw)
}

#[no_mangle]
pub extern "system" fn Java_app_snotes_NativeVault_nativeCreate(
    mut env: JNIEnv<'_>,
    _this: JObject<'_>,
    dir: JString<'_>,
    device: JString<'_>,
    passphrase: JString<'_>,
) -> jstring {
    let dir = text(&mut env, &dir);
    let device = text(&mut env, &device);
    let passphrase = text(&mut env, &passphrase);
    reply(&mut env, move || {
        session().create(&dir?, &device?, &passphrase?)
    })
}

#[no_mangle]
pub extern "system" fn Java_app_snotes_NativeVault_nativeOpen(
    mut env: JNIEnv<'_>,
    _this: JObject<'_>,
    dir: JString<'_>,
    device: JString<'_>,
    passphrase: JString<'_>,
) -> jstring {
    let dir = text(&mut env, &dir);
    let device = text(&mut env, &device);
    let passphrase = text(&mut env, &passphrase);
    reply(&mut env, move || {
        session().open(&dir?, &device?, &passphrase?)
    })
}

#[no_mangle]
pub extern "system" fn Java_app_snotes_NativeVault_nativeLock(
    mut env: JNIEnv<'_>,
    _this: JObject<'_>,
) -> jstring {
    reply(&mut env, || {
        session().lock();
        Ok(String::new())
    })
}

#[no_mangle]
pub extern "system" fn Java_app_snotes_NativeVault_nativeList(
    mut env: JNIEnv<'_>,
    _this: JObject<'_>,
) -> jstring {
    reply(&mut env, || session().list())
}

#[no_mangle]
pub extern "system" fn Java_app_snotes_NativeVault_nativeShow(
    mut env: JNIEnv<'_>,
    _this: JObject<'_>,
    note_id: JString<'_>,
) -> jstring {
    let note_id = text(&mut env, &note_id);
    reply(&mut env, move || session().show(&note_id?))
}

#[no_mangle]
pub extern "system" fn Java_app_snotes_NativeVault_nativeAdd(
    mut env: JNIEnv<'_>,
    _this: JObject<'_>,
    category: JString<'_>,
    title: JString<'_>,
    body: JString<'_>,
) -> jstring {
    let category = text(&mut env, &category);
    let title = text(&mut env, &title);
    let body = text(&mut env, &body);
    reply(&mut env, move || {
        session().add(&category?, &title?, &body?)
    })
}

#[no_mangle]
pub extern "system" fn Java_app_snotes_NativeVault_nativeEdit(
    mut env: JNIEnv<'_>,
    _this: JObject<'_>,
    note_id: JString<'_>,
    category: JString<'_>,
    title: JString<'_>,
    body: JString<'_>,
) -> jstring {
    let note_id = text(&mut env, &note_id);
    let category = text(&mut env, &category);
    let title = text(&mut env, &title);
    let body = text(&mut env, &body);
    reply(&mut env, move || {
        session().edit(&note_id?, &category?, &title?, &body?)
    })
}

#[no_mangle]
pub extern "system" fn Java_app_snotes_NativeVault_nativeDelete(
    mut env: JNIEnv<'_>,
    _this: JObject<'_>,
    note_id: JString<'_>,
) -> jstring {
    let note_id = text(&mut env, &note_id);
    reply(&mut env, move || session().delete(&note_id?))
}

#[no_mangle]
pub extern "system" fn Java_app_snotes_NativeVault_nativeResolve(
    mut env: JNIEnv<'_>,
    _this: JObject<'_>,
    note_id: JString<'_>,
    version_id: JString<'_>,
) -> jstring {
    let note_id = text(&mut env, &note_id);
    let version_id = text(&mut env, &version_id);
    reply(&mut env, move || {
        session().resolve(&note_id?, &version_id?)
    })
}
