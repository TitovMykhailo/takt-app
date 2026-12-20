import Foundation
import LocalAuthentication
import Security
import UIKit
import Shared

/// Face ID / Touch ID / the phone's code for «Вход по Face ID», and the Keychain for the cloud key.
final class SecurityBridge: NSObject, IosSecurityBridge {
    private let service = "app.takt.secrets"
    private var leaveActions: [() -> Void] = []
    private var observer: NSObjectProtocol?

    func lockLabel() -> String? {
        let context = LAContext()
        var error: NSError?
        guard context.canEvaluatePolicy(.deviceOwnerAuthentication, error: &error) else { return nil }
        _ = context.canEvaluatePolicy(.deviceOwnerAuthenticationWithBiometrics, error: nil)
        switch context.biometryType {
        case .faceID: return "Face ID"
        case .touchID: return "Touch ID"
        default:
            if #available(iOS 17.0, *), context.biometryType == .opticID { return "Optic ID" }
            return "коду телефона"
        }
    }

    func authenticate(reason: String, done: @escaping (KotlinBoolean) -> Void) {
        let context = LAContext()
        context.localizedCancelTitle = String(localized: "Отмена")
        context.evaluatePolicy(.deviceOwnerAuthentication, localizedReason: reason) { ok, _ in
            DispatchQueue.main.async { done(KotlinBoolean(value: ok)) }
        }
    }

    func onBackground(action: @escaping () -> Void) {
        leaveActions.append(action)
        if observer == nil {
            observer = NotificationCenter.default.addObserver(
                forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main
            ) { [weak self] _ in self?.leaveActions.forEach { $0() } }
        }
    }

    private func query(_ name: String) -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service, kSecAttrAccount as String: name]
    }

    func readSecret(name: String) -> String? {
        var q = query(name)
        q[kSecReturnData as String] = true
        q[kSecMatchLimit as String] = kSecMatchLimitOne
        var out: CFTypeRef?
        guard SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess, let data = out as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    func writeSecret(name: String, value: String?) {
        SecItemDelete(query(name) as CFDictionary)
        guard let value, !value.isEmpty, let data = value.data(using: .utf8) else { return }
        var q = query(name)
        q[kSecValueData as String] = data
        // Never leaves this phone (no iCloud Keychain, not in backups to other devices).
        q[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        SecItemAdd(q as CFDictionary, nil)
    }
}
