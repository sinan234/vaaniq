import EventKit
import Foundation

/// Reminders + calendar events via EventKit. Natural-language time hints
/// from the model ("tomorrow at 5 pm") are parsed with NSDataDetector,
/// Apple's own date detector — no extra model needed.
@MainActor
public final class EventKitService {
    public enum ServiceError: LocalizedError {
        case accessDenied(String)
        case noDefaultCalendar
        case saveFailed(String)

        public var errorDescription: String? {
            switch self {
            case .accessDenied(let what):
                return "\(what) access denied. Enable it in Settings → Privacy."
            case .noDefaultCalendar:
                return "No default calendar/reminder list found."
            case .saveFailed(let message):
                return message
            }
        }
    }

    private let store = EKEventStore()

    public init() {}

    public func createReminder(title: String, dueHint: String) async throws -> String {
        let granted = try await store.requestFullAccessToReminders()
        guard granted else { throw ServiceError.accessDenied("Reminders") }
        guard let calendar = store.defaultCalendarForNewReminders() else {
            throw ServiceError.noDefaultCalendar
        }
        let reminder = EKReminder(eventStore: store)
        reminder.title = title
        reminder.calendar = calendar
        if let parsed = Self.parseDate(hint: dueHint) {
            let date = Self.rollForward(parsed)
            reminder.dueDateComponents = Calendar.current.dateComponents(
                [.year, .month, .day, .hour, .minute], from: date)
            reminder.addAlarm(EKAlarm(absoluteDate: date))
        }
        do {
            try store.save(reminder, commit: true)
        } catch {
            throw ServiceError.saveFailed(error.localizedDescription)
        }
        return "Reminder set: \(title)"
    }

    public func createEvent(title: String, whenHint: String) async throws -> String {
        let granted = try await store.requestWriteOnlyAccessToEvents()
        guard granted else { throw ServiceError.accessDenied("Calendar") }
        guard let calendar = store.defaultCalendarForNewEvents else {
            throw ServiceError.noDefaultCalendar
        }
        let start = Self.parseDate(hint: whenHint).map(Self.rollForward)
            ?? Calendar.current.date(byAdding: .hour, value: 1, to: Date())!
        let event = EKEvent(eventStore: store)
        event.title = title
        event.calendar = calendar
        event.startDate = start
        event.endDate = start.addingTimeInterval(3600)
        do {
            try store.save(event, span: .thisEvent, commit: true)
        } catch {
            throw ServiceError.saveFailed(error.localizedDescription)
        }
        let formatter = DateFormatter()
        formatter.dateStyle = .medium
        formatter.timeStyle = .short
        return "Event created: \(title) on \(formatter.string(from: start))"
    }

    /// A time already past today (e.g. "at 5 pm" said at 6 pm) means
    /// tomorrow, not the past.
    static func rollForward(_ date: Date) -> Date {
        guard date < Date() else { return date }
        return Calendar.current.date(byAdding: .day, value: 1, to: date) ?? date
    }

    /// "tomorrow at 5 pm", "friday 10 am", "at 6" -> Date, best effort.
    public static func parseDate(hint: String) -> Date? {
        let text = hint.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return nil }
        let detector = try? NSDataDetector(
            types: NSTextCheckingResult.CheckingType.date.rawValue)
        let range = NSRange(text.startIndex..., in: text)
        if let match = detector?.firstMatch(in: text, range: range), let date = match.date {
            return date
        }
        // NSDataDetector sometimes needs a fuller sentence.
        let padded = "remind me \(text)"
        let paddedRange = NSRange(padded.startIndex..., in: padded)
        return detector?.firstMatch(in: padded, range: paddedRange)?.date
    }
}
