//! JNI entry points for `com.theglitchh.NothingLand.core.Native`.
//!
//! The whole bridge is one function: Java passes an operation name and its
//! arguments as JSON, Rust answers with JSON. A panic never crosses into Java;
//! it comes back as `{"error": ...}` and the Java side falls back to a safe default.

use jni::objects::{JClass, JString};
use jni::sys::jstring;
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};

fn read(env: &mut JNIEnv, s: &JString) -> String {
    if s.is_null() {
        return String::new();
    }
    env.get_string(s).map(|v| v.into()).unwrap_or_default()
}

/// `static native String call(String op, String args)`
#[no_mangle]
pub extern "system" fn Java_com_theglitchh_NothingLand_core_Native_call<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    op: JString<'local>,
    args: JString<'local>,
) -> jstring {
    let op = read(&mut env, &op);
    let args = read(&mut env, &args);
    let out = catch_unwind(AssertUnwindSafe(|| omniland_core::call(&op, &args)))
        .unwrap_or_else(|_| omniland_core::error_json("panic"));
    match env.new_string(out) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

/// `static native String version()` — used to check that the library loaded.
#[no_mangle]
pub extern "system" fn Java_com_theglitchh_NothingLand_core_Native_version<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jstring {
    match env.new_string(omniland_core::VERSION) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}
