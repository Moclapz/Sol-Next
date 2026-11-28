// Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project (Apache-2.0)
// See LICENSE and NOTICE for attribution.

//! Cargo build script for `sol-kernel`:
//! 1. Copies out-of-tree sealed `vault_blob.rs` (when `SOL_VAULT_BLOB_RS` is provided) or falls
//!    back to the zero-key stub `src/vault_blob_empty.rs` so open-source builds compile cleanly.
//! 2. Generates a compile-time obfuscation salt (`OUT_DIR/shield_salt.rs`) for `shield.rs`.
//! 3. On Android shared-library builds, emits a linker version script exporting only JNI entry
//!    points and hiding internal symbols.

use std::env;
use std::fs;
use std::path::PathBuf;

fn fnv1a64(bytes: &[u8]) -> u64 {
    let mut h: u64 = 0xcbf29ce484222325;
    for &b in bytes {
        h ^= b as u64;
        h = h.wrapping_mul(0x100000001b3);
    }
    h
}

fn main() {
    println!("cargo:rerun-if-env-changed=SOL_VAULT_BLOB_RS");
    println!("cargo:rerun-if-env-changed=SOL_SHIELD_SEED");
    println!("cargo:rerun-if-changed=src/vault_blob_empty.rs");
    let out_dir = PathBuf::from(env::var("OUT_DIR").expect("OUT_DIR missing"));

    let dst = out_dir.join("vault_blob.rs");
    if let Ok(src_path) = env::var("SOL_VAULT_BLOB_RS") {
        let p = PathBuf::from(src_path.trim());
        if p.is_file() {
            println!("cargo:rerun-if-changed={}", p.display());
            fs::copy(&p, &dst).expect("failed to copy SOL_VAULT_BLOB_RS");
        } else {
            fs::copy("src/vault_blob_empty.rs", &dst).expect("failed to copy vault_blob_empty.rs");
        }
    } else {
        fs::copy("src/vault_blob_empty.rs", &dst).expect("failed to copy vault_blob_empty.rs");
    }

    let seed = env::var("SOL_SHIELD_SEED").unwrap_or_else(|_| {
        format!(
            "sol-next-chongyang-{}-{}",
            env::var("CARGO_PKG_VERSION").unwrap_or_default(),
            env::var("TARGET").unwrap_or_default()
        )
    });
    let salt = fnv1a64(seed.as_bytes()) | 1;
    let salt_rs = format!(
        "pub const SHIELD_SALT: u64 = 0x{salt:016x}u64;\n\
         pub const SHIELD_MASK_A: u8 = 0x{:02x}u8;\n\
         pub const SHIELD_MASK_B: u8 = 0x{:02x}u8;\n",
        ((salt >> 8) & 0xff) as u8 | 0x25,
        ((salt >> 24) & 0xff) as u8 | 0x5a,
    );
    fs::write(out_dir.join("shield_salt.rs"), salt_rs).expect("failed to write shield_salt.rs");

    let target_os = env::var("CARGO_CFG_TARGET_OS").unwrap_or_default();
    if target_os == "android" {
        let ver_script = out_dir.join("sol_jni_exports.map");
        fs::write(
            &ver_script,
            "{\n  global:\n    Java_ai_sol_next_kernel_SolNativeKernel_*;\n    SOL_KERNEL_AUTHOR_WATERMARK;\n  local:\n    *;\n};\n",
        )
        .expect("failed to write linker version script");
        println!("cargo:rustc-cdylib-link-arg=-Wl,--version-script={}", ver_script.display());
        println!("cargo:rustc-cdylib-link-arg=-Wl,--gc-sections");
    }
}
