import SwiftUI
import SharedUI
import UserNotifications

@main
struct iOSApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var appDelegate

    var body: some Scene {
        WindowGroup {
            ContentView(app: appDelegate.app)
                .onOpenURL { url in appDelegate.app.openUrl(url: url.absoluteString) }
        }
    }
}

/// Owns the Kotlin app (graph and root component) for the process and hands its state to iOS state restoration.
final class AppDelegate: NSObject, UIApplicationDelegate, UNUserNotificationCenterDelegate {
    let app = IosApp()

    /// SwiftUI puts its own object in UIApplication.delegate, so the scene delegate finds the app here.
    fileprivate static var current: AppDelegate?

    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
        AppDelegate.current = self
        // Before the launch ends, or a tap that started the app is lost.
        UNUserNotificationCenter.current().delegate = self
        app.start()
        return true
    }

    /// Adds a scene delegate so the home screen quick action reaches the app.
    func application(
        _ application: UIApplication,
        configurationForConnecting connectingSceneSession: UISceneSession,
        options: UIScene.ConnectionOptions
    ) -> UISceneConfiguration {
        let configuration = UISceneConfiguration(name: nil, sessionRole: connectingSceneSession.role)
        configuration.delegateClass = SceneDelegate.self
        return configuration
    }

    func application(_ application: UIApplication, shouldSaveSecureApplicationState coder: NSCoder) -> Bool {
        app.saveState(coder: coder)
        return true
    }

    func application(_ application: UIApplication, shouldRestoreSecureApplicationState coder: NSCoder) -> Bool {
        app.restoreState(coder: coder)
        return true
    }

    /// The app is in front, where no message is announced (MessageNotifier). What still comes here corrects one that is
    /// in the list, or was on its way when the app was opened: into the list, with no banner and no sound.
    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        completionHandler([.list])
    }

    /// A tap on a message notification, also the one that started the app, opens its chat. "Reply" and "Mark as read" work with no
    /// screen, and iOS gets its answer when they are stored: it may suspend the app right after it.
    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse,
        withCompletionHandler completionHandler: @escaping () -> Void
    ) {
        guard response.actionIdentifier == UNNotificationDefaultActionIdentifier else {
            app.answerNotification(response: response, done: completionHandler)
            return
        }
        if let link = response.notification.request.content.userInfo["link"] as? String {
            app.openLink(url: link)
        }
        completionHandler()
    }
}

/// Opens the emergency wipe screen (C11) from the home screen quick action, on a cold start and while running.
final class SceneDelegate: NSObject, UIWindowSceneDelegate {
    func scene(_ scene: UIScene, willConnectTo session: UISceneSession, options connectionOptions: UIScene.ConnectionOptions) {
        if let item = connectionOptions.shortcutItem {
            _ = SceneDelegate.handle(item)
        }
    }

    func windowScene(
        _ windowScene: UIWindowScene,
        performActionFor shortcutItem: UIApplicationShortcutItem,
        completionHandler: @escaping (Bool) -> Void
    ) {
        completionHandler(SceneDelegate.handle(shortcutItem))
    }

    private static func handle(_ item: UIApplicationShortcutItem) -> Bool {
        guard item.type.hasSuffix(".wipe"), let app = AppDelegate.current?.app else { return false }
        app.openWipe()
        return true
    }
}
