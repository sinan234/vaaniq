import SwiftUI
import WidgetKit

/// Tap-to-talk widget: Home Screen (small/medium) and Lock Screen
/// (circular/rectangular/inline). Tapping opens Vaaniq via the
/// vaaniq://listen deep link, which opens Vaaniq with the mic armed
/// (one tap to talk; deep links never auto-record, by design).
/// No App Group / shared data needed: the widget is a pure launcher,
/// so it holds no user data at all.
struct VaaniqWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "VaaniqWidget", provider: Provider()) { entry in
            VaaniqWidgetView(entry: entry)
                .widgetURL(URL(string: "vaaniq://listen"))
        }
        .configurationDisplayName("Ask Vaaniq")
        .description("Tap to talk to Vaaniq, your on-device assistant.")
        .supportedFamilies([
            .systemSmall, .systemMedium,
            .accessoryCircular, .accessoryRectangular, .accessoryInline,
        ])
    }

    struct Entry: TimelineEntry {
        let date: Date
    }

    struct Provider: TimelineProvider {
        func placeholder(in context: Context) -> Entry { Entry(date: Date()) }

        func getSnapshot(in context: Context,
                         completion: @escaping (Entry) -> Void) {
            completion(Entry(date: Date()))
        }

        func getTimeline(in context: Context,
                         completion: @escaping (Timeline<Entry>) -> Void) {
            // Static launcher: one entry, never needs refreshing.
            completion(Timeline(entries: [Entry(date: Date())], policy: .never))
        }
    }
}

struct VaaniqWidgetView: View {
    @Environment(\.widgetFamily) private var family
    let entry: VaaniqWidget.Entry

    var body: some View {
        switch family {
        case .accessoryInline:
            Label("Ask Vaaniq", systemImage: "waveform.circle.fill")
                .containerBackground(.clear, for: .widget)
        case .accessoryCircular:
            ZStack {
                AccessoryWidgetBackground()
                Image(systemName: "waveform")
                    .font(.title3)
            }
            .accessibilityLabel("Ask Vaaniq")
            .containerBackground(.clear, for: .widget)
        case .accessoryRectangular:
            HStack(spacing: 8) {
                Image(systemName: "waveform.circle.fill")
                    .font(.title2)
                VStack(alignment: .leading) {
                    Text("Vaaniq")
                        .font(.headline)
                    Text("Tap to talk")
                        .font(.caption)
                }
                Spacer()
            }
            .containerBackground(.clear, for: .widget)
        default:
            VStack(spacing: 10) {
                ZStack {
                    Circle()
                        .fill(RadialGradient(
                            colors: [.white, .cyan, .blue.opacity(0.4), .clear],
                            center: .center, startRadius: 2, endRadius: 42))
                        .frame(width: 64, height: 64)
                    Image(systemName: "mic.fill")
                        .font(.system(size: 22, weight: .semibold))
                        .foregroundStyle(.black)
                }
                Text("VAANIQ")
                    .font(.system(size: 15, weight: .bold, design: .rounded))
                    .tracking(3)
                    .foregroundStyle(.cyan)
                Text("Tap to open · on-device")
                    .font(.caption)
                    .foregroundStyle(.white.opacity(0.7))
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .containerBackground(
                LinearGradient(
                    colors: [Color(red: 0.02, green: 0.04, blue: 0.10), .black],
                    startPoint: .top, endPoint: .bottom),
                for: .widget)
            .accessibilityLabel("Ask Vaaniq, tap to talk")
        }
    }
}

@main
struct VaaniqWidgetBundle: WidgetBundle {
    var body: some Widget {
        VaaniqWidget()
    }
}
