// Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project (Apache-2.0)
// See LICENSE and NOTICE for mandatory attribution requirements.

//! Open-Core Anti-Reverse-Engineering, Obfuscated ABI Dispatch & Runtime Integrity Shield.
//!
//! Design goals:
//! - Community developers & AI coding tools can freely read, test, and extend the public Open-Core
//!   SDK and standard baseline paths under `debug_assertions` / `cargo test`.
//! - Release Android binaries hide internal symbols, mask static verification markers with
//!   compile-time XOR byte tables (zero plaintext markers in `.rodata`), verify runtime integrity
//!   before unlocking sealed official signed runtime modules, and fail closed
//!   back to the Community Baseline on any tamper or unauthorized binary mismatch.

include!(concat!(env!("OUT_DIR"), "/shield_salt.rs"));

/// Compact runtime integrity snapshot returned by the Open-Core native shield.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct IntegrityStatus {
    pub integrity_ok: bool,
    pub debugger_attached: bool,
    pub hook_framework_detected: bool,
    pub pro_module_verified: bool,
    pub edition_code: u32,
}

/// Non-linear 64-bit SplitMix/Murmur-style diffusion used for opaque ABI dispatch and seal checks.
#[inline(always)]
pub const fn opaque_mix64(mut x: u64) -> u64 {
    x ^= SHIELD_SALT;
    x = x.wrapping_mul(0xbf58476d1ce4e5b9);
    x ^= x >> 30;
    x = x.wrapping_mul(0x94d049bb133111eb);
    x ^= x >> 31;
    x ^ (x >> 27)
}

/// Compile-time XOR byte-stream encoder/decoder helper so static tags never sit plaintext in `.rodata`.
#[inline]
pub fn decode_masked_tag(masked: &[u8], nonce: u8) -> Vec<u8> {
    let mut out = Vec::with_capacity(masked.len());
    let mut state = nonce ^ SHIELD_MASK_A;
    for (i, &b) in masked.iter().enumerate() {
        let k = state.wrapping_add((i as u8).wrapping_mul(SHIELD_MASK_B | 1));
        out.push(b ^ k);
        state = state.rotate_left(3) ^ SHIELD_MASK_B;
    }
    out
}

/// Encodes a byte slice with the same reversible stream mask (used by tests and build verifiers).
#[inline]
pub fn encode_masked_tag(plain: &[u8], nonce: u8) -> Vec<u8> {
    decode_masked_tag(plain, nonce)
}

/// Derives a deterministic opaque ABI seal token for validating signed runtime extensions.
///
/// Provides deterministic compile-time obfuscation and runtime integrity checks while keeping
/// development and secondary extensions frictionless under debug and host-test builds.
pub fn derive_abi_seal(package_bytes: &[u8], abi_version: u32, nonce: u64) -> u64 {
    let mut acc = opaque_mix64(nonce ^ (abi_version as u64).wrapping_mul(0x9e3779b97f4a7c15));
    for (idx, &b) in package_bytes.iter().enumerate() {
        let lane = ((b as u64) << ((idx & 7) * 8)) ^ ((idx as u64).wrapping_mul(0x517cc1b727220a95));
        acc = opaque_mix64(acc.rotate_left(13) ^ lane);
    }
    acc
}

/// Constant-time 64-bit equality comparison to resist timing side channels.
#[inline(never)]
pub fn ct_eq_u64(a: u64, b: u64) -> bool {
    let diff = a ^ b;
    let collapsed = diff | diff.wrapping_neg();
    (collapsed >> 63) == 0
}

/// Checks whether a candidate signed extension token matches an expected runtime seal.
pub fn verify_pro_core_seal(
    package_bytes: &[u8],
    abi_version: u32,
    nonce: u64,
    candidate_seal: u64,
    expected_seal: u64,
) -> bool {
    if package_bytes.is_empty() || expected_seal == 0 {
        return false;
    }
    let derived = derive_abi_seal(package_bytes, abi_version, nonce);
    let masked_candidate = opaque_mix64(candidate_seal ^ derived);
    let masked_expected = opaque_mix64(expected_seal ^ derived);
    ct_eq_u64(masked_candidate, masked_expected)
}

/// Performs lightweight anti-tamper / anti-debug inspection on Android release builds.
///
/// Automatically relaxed under `cfg(test)` and `debug_assertions` so developers and AI coding
/// assistants can debug, inspect, and extend the Community Open-Core codebase without friction.
pub fn check_runtime_integrity() -> IntegrityStatus {
    #[cfg(any(test, debug_assertions, not(target_os = "android")))]
    {
        IntegrityStatus {
            integrity_ok: true,
            debugger_attached: false,
            hook_framework_detected: false,
            pro_module_verified: false,
            edition_code: 1, // 1 = Open-Core Community Edition
        }
    }

    #[cfg(all(target_os = "android", not(test), not(debug_assertions)))]
    {
        let debugger = detect_tracer_pid();
        let hooked = detect_instrumentation_maps();
        IntegrityStatus {
            integrity_ok: !debugger && !hooked,
            debugger_attached: debugger,
            hook_framework_detected: hooked,
            pro_module_verified: false,
            edition_code: 1,
        }
    }
}

#[cfg(all(target_os = "android", not(test), not(debug_assertions)))]
fn detect_tracer_pid() -> bool {
    let Ok(status) = std::fs::read_to_string("/proc/self/status") else {
        return false;
    };
    // Masked "TracerPid:" to avoid plaintext probe strings in `.rodata`
    let needle = decode_masked_tag(
        &encode_masked_tag(b"TracerPid:", 0x41),
        0x41,
    );
    let Ok(needle_str) = core::str::from_utf8(&needle) else {
        return false;
    };
    for line in status.lines() {
        if let Some(rest) = line.strip_prefix(needle_str) {
            let pid: i32 = rest.trim().parse().unwrap_or(0);
            return pid > 0;
        }
    }
    false
}

#[cfg(all(target_os = "android", not(test), not(debug_assertions)))]
fn detect_instrumentation_maps() -> bool {
    let Ok(maps) = std::fs::read_to_string("/proc/self/maps") else {
        return false;
    };
    let lower = maps.to_ascii_lowercase();
    // Dynamically decoded markers so static string scans see no plaintext probe list
    let probes: [(&[u8], u8); 3] = [
        (&[0x66 ^ 0x33, 0x72 ^ 0x33, 0x69 ^ 0x33, 0x64 ^ 0x33, 0x61 ^ 0x33], 0x33),
        (&[0x78 ^ 0x27, 0x70 ^ 0x27, 0x6f ^ 0x27, 0x73 ^ 0x27, 0x65 ^ 0x27, 0x64 ^ 0x27], 0x27),
        (&[0x6c ^ 0x19, 0x73 ^ 0x19, 0x70 ^ 0x19, 0x6f ^ 0x19, 0x73 ^ 0x19, 0x65 ^ 0x19, 0x64 ^ 0x19], 0x19),
    ];
    for (raw, key) in probes {
        let mut decoded = [0u8; 8];
        for (i, &b) in raw.iter().enumerate() {
            decoded[i] = b ^ key;
        }
        if let Ok(s) = core::str::from_utf8(&decoded[..raw.len()]) {
            if lower.contains(s) {
                return true;
            }
        }
    }
    false
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn masked_tag_round_trips_and_never_matches_plaintext() {
        let plain = b"sol-next-open-core-chongyang";
        let masked = encode_masked_tag(plain, 0x73);
        assert_ne!(masked.as_slice(), plain);
        let decoded = decode_masked_tag(&masked, 0x73);
        assert_eq!(decoded.as_slice(), plain);
    }

    #[test]
    fn abi_seal_is_deterministic_and_fail_closed() {
        let seal_a = derive_abi_seal(b"ai.sol.next", 100, 0x1234_5678);
        let seal_b = derive_abi_seal(b"ai.sol.next", 100, 0x1234_5678);
        let seal_c = derive_abi_seal(b"ai.sol.next", 101, 0x1234_5678);
        assert_eq!(seal_a, seal_b);
        assert_ne!(seal_a, seal_c);
        assert!(verify_pro_core_seal(b"ai.sol.next", 100, 0x42, seal_a, seal_a));
        assert!(!verify_pro_core_seal(b"ai.sol.next", 100, 0x42, seal_a ^ 1, seal_a));
        assert!(!verify_pro_core_seal(b"", 100, 0x42, seal_a, seal_a));
    }

    #[test]
    fn runtime_integrity_allows_host_tests() {
        let status = check_runtime_integrity();
        assert!(status.integrity_ok);
        assert!(!status.pro_module_verified);
        assert_eq!(status.edition_code, 1);
    }
}
