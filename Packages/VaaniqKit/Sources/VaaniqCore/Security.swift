import Darwin
import Foundation
import LocalAuthentication
import os

/// Structured logging. Never log tokens, email bodies, or transcripts —
/// categories and event names only (privacy by design).
public enum VaaniqLog {
    public static let app = Logger(subsystem: "dev.sinan.vaaniq", category: "app")
    public static let inference = Logger(subsystem: "dev.sinan.vaaniq", category: "inference")
    public static let actions = Logger(subsystem: "dev.sinan.vaaniq", category: "actions")
    public static let security = Logger(subsystem: "dev.sinan.vaaniq", category: "security")
}

/// Optional Face ID / Touch ID gate before sensitive actions
/// (sending email, opening the inbox). Off by default; user enables it
/// in Settings. Falls back to device passcode via LocalAuthentication.
public enum BiometricGate {
    public static let settingKey = "vaaniq.requireBiometrics"

    public static var isEnabled: Bool {
        UserDefaults.standard.bool(forKey: settingKey)
    }

    /// Returns true if the action may proceed.
    public static func authorize(reason: String) async -> Bool {
        guard isEnabled else { return true }
        let context = LAContext()
        context.localizedFallbackTitle = "Use passcode"
        var error: NSError?
        guard context.canEvaluatePolicy(.deviceOwnerAuthentication, error: &error) else {
            VaaniqLog.security.warning("Biometrics unavailable; denying sensitive action")
            return false
        }
        do {
            return try await context.evaluatePolicy(
                .deviceOwnerAuthentication, localizedReason: reason)
        } catch {
            VaaniqLog.security.notice("Biometric gate denied")
            return false
        }
    }
}

/// Best-effort environment integrity signals. Honest limits: these are
/// trivially bypassed on a jailbroken device and are a warning signal,
/// not a security boundary (see SECURITY.md).
public enum EnvironmentIntegrity {
    /// Cached: the sandbox probe writes a file, so never run it per render.
    public static let isLikelyJailbroken: Bool = computeJailbroken()

    private static func computeJailbroken() -> Bool {
        #if targetEnvironment(simulator)
        return false
        #else
        let suspiciousPaths = [
            "/Applications/Cydia.app", "/Applications/Sileo.app",
            "/Library/MobileSubstrate/MobileSubstrate.dylib",
            "/bin/bash", "/usr/sbin/sshd", "/etc/apt",
            "/private/var/lib/apt/",
        ]
        if suspiciousPaths.contains(where: { FileManager.default.fileExists(atPath: $0) }) {
            return true
        }
        // Sandbox escape probe: writing outside the container should fail.
        let probe = "/private/vaaniq_probe_\(UUID().uuidString)"
        do {
            try "probe".write(toFile: probe, atomically: true, encoding: .utf8)
            try? FileManager.default.removeItem(atPath: probe)
            return true
        } catch {
            return false
        }
        #endif
    }

    public static var isDebuggerAttached: Bool {
        var info = kinfo_proc()
        var mib: [Int32] = [CTL_KERN, KERN_PROC, KERN_PROC_PID, getpid()]
        var size = MemoryLayout<kinfo_proc>.stride
        let mibCount = UInt32(mib.count)
        let result = sysctl(&mib, mibCount, &info, &size, nil, 0)
        guard result == 0 else { return false }
        return (info.kp_proc.p_flag & P_TRACED) != 0
    }
}
