import Foundation

/// Speech languages Vaaniq can listen and reply in. One setting drives
/// speech recognition, text-to-speech, and the LLM system prompt, so
/// "vaani" really does speak your language. Availability of on-device
/// recognition/voices depends on the iPhone; recognition is on-device
/// only and errors clearly when unavailable (see VaaniqVoice).
public enum VaaniqLanguage: String, CaseIterable, Identifiable {
    case englishIndia = "en-IN"
    case malayalam = "ml-IN"
    case hindi = "hi-IN"
    case tamil = "ta-IN"
    case arabic = "ar-SA"

    public var id: String { rawValue }

    public var displayName: String {
        switch self {
        case .englishIndia: return "English (India)"
        case .malayalam: return "Malayalam · മലയാളം"
        case .hindi: return "Hindi · हिन्दी"
        case .tamil: return "Tamil · தமிழ்"
        case .arabic: return "Arabic · العربية"
        }
    }

    /// Name used inside the LLM system prompt.
    public var promptName: String {
        switch self {
        case .englishIndia: return "English"
        case .malayalam: return "Malayalam"
        case .hindi: return "Hindi"
        case .tamil: return "Tamil"
        case .arabic: return "Arabic"
        }
    }

    public var locale: Locale { Locale(identifier: rawValue) }

    public static let settingKey = "vaaniq.language"

    public static var current: VaaniqLanguage {
        get {
            UserDefaults.standard.string(forKey: settingKey)
                .flatMap(VaaniqLanguage.init(rawValue:)) ?? .englishIndia
        }
        set { UserDefaults.standard.set(newValue.rawValue, forKey: settingKey) }
    }
}
