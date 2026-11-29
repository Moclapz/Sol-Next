//! Cargo build script for `sol-kernel`: copies out-of-tree sealed `vault_blob.rs`
//! (when `SOL_VAULT_BLOB_RS` is provided by `rust/sol-builder`) into `OUT_DIR/vault_blob.rs`,
//! or falls back to the zero-key stub `src/vault_blob_empty.rs` so open-source builds compile cleanly.
use std::env;
use std::fs;
use std::path::PathBuf;

fn main() {
    println!("cargo:rerun-if-env-changed=SOL_VAULT_BLOB_RS");
    println!("cargo:rerun-if-changed=src/vault_blob_empty.rs");
    let out_dir = PathBuf::from(env::var("OUT_DIR").expect("OUT_DIR missing"));
    let dst = out_dir.join("vault_blob.rs");
    if let Ok(src_path) = env::var("SOL_VAULT_BLOB_RS") {
        let p = PathBuf::from(src_path.trim());
        if p.is_file() {
            println!("cargo:rerun-if-changed={}", p.display());
            fs::copy(&p, &dst).expect("failed to copy SOL_VAULT_BLOB_RS");
            return;
        }
    }
    fs::copy("src/vault_blob_empty.rs", &dst).expect("failed to copy vault_blob_empty.rs");
}
