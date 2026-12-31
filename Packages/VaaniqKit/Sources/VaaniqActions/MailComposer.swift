import MessageUI
import SwiftUI

/// Prefilled system mail composer. This is the zero-setup email path:
/// no API keys, works with whatever account is in Apple Mail, and the
/// user always reviews and taps Send themselves (confirm-before-send).
public struct MailComposerView: UIViewControllerRepresentable {
    public let to: String
    public let subject: String
    public let body: String
    public var onFinish: (MFMailComposeResult) -> Void

    public init(to: String, subject: String, body: String,
                onFinish: @escaping (MFMailComposeResult) -> Void) {
        self.to = to; self.subject = subject; self.body = body; self.onFinish = onFinish
    }

    public func makeUIViewController(context: Context) -> MFMailComposeViewController {
        let composer = MFMailComposeViewController()
        composer.mailComposeDelegate = context.coordinator
        if !to.isEmpty { composer.setToRecipients([to]) }
        composer.setSubject(subject)
        composer.setMessageBody(body, isHTML: false)
        return composer
    }

    public func updateUIViewController(_ controller: MFMailComposeViewController, context: Context) {}

    public func makeCoordinator() -> Coordinator { Coordinator(onFinish: onFinish) }

    public final class Coordinator: NSObject, MFMailComposeViewControllerDelegate {
        let onFinish: (MFMailComposeResult) -> Void
        init(onFinish: @escaping (MFMailComposeResult) -> Void) { self.onFinish = onFinish }

        public func mailComposeController(_ controller: MFMailComposeViewController,
                                   didFinishWith result: MFMailComposeResult,
                                   error: Error?) {
            controller.dismiss(animated: true)
            onFinish(result)
        }
    }

    public static var canSendMail: Bool { MFMailComposeViewController.canSendMail() }
}
