import SwiftUI
import AVFoundation
import UIKit // Import UIKit for UIViewController specifics
import application // Import your KMP shared module (ensure this is the correct name)

struct ComposeView: UIViewControllerRepresentable {
	// Use the specific type of your container view controller
	typealias UIViewControllerType = MyUIViewController
	typealias Context = UIViewControllerRepresentableContext<Self>
	
	let app: AniIosApplication
	
	func makeUIViewController(context: Context) -> UIViewControllerType {
		let containerController = MyUIViewController()
		containerController.view.backgroundColor = .systemBackground
		
		// --- Embed KMP View Controller ---
		let kmpViewController = AniIosKt.MainViewController(
			app: app
		) // Create the KMP UIViewController instance
		
		// 1. Add the KMP VC as a child of the container VC
		containerController.addChild(kmpViewController)
		
		// 2. Add the KMP VC's view as a subview to the container VC's view
		containerController.view.addSubview(kmpViewController.view)
		
		// 3. Set up layout constraints to make the KMP VC's view fill the container
		kmpViewController.view.translatesAutoresizingMaskIntoConstraints = false
		NSLayoutConstraint.activate([
			kmpViewController.view.leadingAnchor.constraint(equalTo: containerController.view.leadingAnchor),
			kmpViewController.view.trailingAnchor.constraint(equalTo: containerController.view.trailingAnchor),
			kmpViewController.view.topAnchor.constraint(equalTo: containerController.view.topAnchor),
			kmpViewController.view.bottomAnchor.constraint(equalTo: containerController.view.bottomAnchor)
		])
		
		
		// 4. Notify the child view controller that it has been moved to a parent
		kmpViewController.didMove(toParent: containerController)
		// --- End Embed KMP View Controller ---
		
		if #available(iOS 16.0, *) {
			kmpViewController.setNeedsUpdateOfSupportedInterfaceOrientations()
		} else {
			UIViewController.attemptRotationToDeviceOrientation()
		}
		
		return containerController
	}
	
	func updateUIViewController(_ uiViewController: UIViewControllerType, context: Context) {
		// This method is used to pass data updates from SwiftUI to the UIViewController.
		// Not needed for the current fullscreen/system bar problem.
	}
}

class MyUIViewController : UIViewController {
    private var duoBarGuide: UILayoutGuide?
    private var lastDuoBarFrame: CGRect = .null
    private var lastDuoBarViewport: CGSize = .zero

    override func viewDidLoad() {
        super.viewDidLoad()
        if #available(iOS 27.2, *) {
            configureDuoBarGuide()
            registerForTraitChanges(UITraitCollection.systemTraitsAffectingVerticalBarEdge) { (self: MyUIViewController, _) in
                self.configureDuoBarGuide()
            }
        }
    }

    @available(iOS 27.2, *)
    private func configureDuoBarGuide() {
        let edge: NSDirectionalRectEdge
        switch traitCollection.verticalBarEdge {
        case .leading: edge = .leading
        case .trailing: edge = .trailing
        default:
            duoBarGuide = nil
            lastDuoBarFrame = .null
            DuoSystemBarLayout.shared.clear()
            return
        }
        duoBarGuide = view.layoutGuide(for: .bar(onEdge: edge))
        view.setNeedsLayout()
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        if #available(iOS 27.2, *) {
            // Inner portrait has a horizontal status bar, hence no vertical bar guide.
            // Use the actual fold region when available; the phone-only size fallback
            // covers a fully flattened display whose division region is inactive.
            let bounds = view.bounds
            let short = min(bounds.width, bounds.height)
            let long = max(bounds.width, bounds.height)
            let foldRegion = !view.reservedRegions(kind: .division, options: .includeInactive).isEmpty
            let innerPhone = UIDevice.current.userInterfaceIdiom == .phone
                && short >= 600 && long >= 840 && long < short * 1.65
            DuoSystemBarLayout.shared.updateInnerViewport(active: foldRegion || innerPhone)
        }
        guard let guide = duoBarGuide else { return }
        let rect = guide.layoutFrame
        guard rect.width > 0, rect.height > 0 else { return }
        if rect == lastDuoBarFrame && view.bounds.size == lastDuoBarViewport { return }
        lastDuoBarFrame = rect
        lastDuoBarViewport = view.bounds.size
        DuoSystemBarLayout.shared.update(
            x: Double(rect.minX), y: Double(rect.minY),
            width: Double(rect.width), height: Double(rect.height),
            viewportWidth: Double(view.bounds.width), viewportHeight: Double(view.bounds.height)
        )
    }

	override var preferredStatusBarUpdateAnimation: UIStatusBarAnimation {
		return .slide
	}
	
	override var prefersHomeIndicatorAutoHidden: Bool {
		return MainViewControllerPropertyProvider.shared.prefersHomeIndicatorAutoHidden
	}
}

struct ContentView: View {
	let app: AniIosApplication
    @State private var statusBarHidden = false
	
	var body: some View {
		ComposeView(app: app)
			.ignoresSafeArea(.all)
            .statusBarHidden(statusBarHidden)
            .onReceive(NotificationCenter.default.publisher(for: Notification.Name("AnimekoSystemBarsHidden"))) { _ in
                statusBarHidden = true
            }
            .onReceive(NotificationCenter.default.publisher(for: Notification.Name("AnimekoSystemBarsVisible"))) { _ in
                statusBarHidden = false
            }
		// .ignoresSafeArea(.keyboard)
	}
}

class SwiftBridgeImpl : ISwiftBridge {
    func createEnhancedPlayerView(player: AVPlayer, onUnavailable: @escaping () -> Void) -> UIView {
        EnhancedPlayerView(player: player, onUnavailable: onUnavailable)
    }

    func updateEnhancedPlayerView(view: UIView, mode: Int32, aspect: Int32) {
        (view as? EnhancedPlayerView)?.update(mode: Int(mode), aspect: Int(aspect))
    }

    func releaseEnhancedPlayerView(view: UIView) {
        (view as? EnhancedPlayerView)?.close()
    }

	func navigationController(_ receiver: UIViewController) -> UINavigationController? {
		return receiver.navigationController
	}
	
	func setDeviceOrientation(uiViewController: UIViewController, fullscreen: Bool) {
        if #available(iOS 27.2, *),
           UIDevice.current.userInterfaceIdiom == .phone,
           let window = uiViewController.view.window,
           let scene = window.windowScene,
           min(window.bounds.width, window.bounds.height) >= 400,
           max(window.bounds.width, window.bounds.height) < 1.65 * min(window.bounds.width, window.bounds.height) {
            AppDelegate.orientationLock = fullscreen ? .landscape : nil
            window.rootViewController?.setNeedsUpdateOfSupportedInterfaceOrientations()
            let allowed = UIApplication.shared.supportedInterfaceOrientations(for: window)
            scene.requestGeometryUpdate(UIWindowScene.GeometryPreferences.iOS(
                interfaceOrientations: fullscreen ? .landscape : allowed
            )) { error in
                NSLog("Animeko scene rotation declined: %@", error.localizedDescription)
            }
            return
        }
        setLegacyDeviceOrientation(uiViewController: uiViewController, fullscreen: fullscreen)
    }

	private func setLegacyDeviceOrientation(uiViewController: UIViewController, fullscreen: Bool) {
		// Get a UIWindowScene from the PlatformWindowMP if available
		
		let orientation = fullscreen ?
		UIDeviceOrientation.landscapeLeft
		:
		UIDeviceOrientation.portrait
		
		// 全屏期间锁定为横屏, 否则从后台切回来时系统会把界面转回竖屏. 必须在请求旋转之前设置.
		AppDelegate.orientationLock = fullscreen ? .landscape : nil

		if #available(iOS 16.0, *) {
			uiViewController.view.window?.rootViewController?.setNeedsUpdateOfSupportedInterfaceOrientations()

			if let scene = uiViewController.view.window?.windowScene {
				// 1. Build the geometry-preferences object
				let geometryPreferences = UIWindowScene.GeometryPreferences.iOS()
				geometryPreferences.interfaceOrientations = fullscreen
				? .landscape         // .landscapeLeft | .landscapeRight, whichever you allow elsewhere
				: .portrait          // .portrait  (or .portraitUpsideDown, etc.)
				
				// 2. Ask the scene to rotate. If the request fails, use the old hack.
				scene.requestGeometryUpdate(geometryPreferences) { error in
					UIDevice.current.setValue(orientation.rawValue, forKey: "orientation")
					UINavigationController.attemptRotationToDeviceOrientation()
					
				}
				
			} else {
				// No UIWindowScene available – fall back to the “old” UIDevice trick
				UIDevice.current.setValue(orientation.rawValue, forKey: "orientation")
				UINavigationController.attemptRotationToDeviceOrientation()
			}
		} else {
			if fullscreen {
				// Force-rotate to landscape-right
				UIDevice.current.setValue(
					UIDeviceOrientation.landscapeRight.rawValue,   // or UIInterfaceOrientation.landscapeRight.rawValue
					forKey: "orientation"
				)
				// Keep the screen awake
				UIApplication.shared.isIdleTimerDisabled = true
				
			} else {
				// Return to portrait / auto-rotation
				UIDevice.current.setValue(
					UIDeviceOrientation.portrait.rawValue,         // or UIInterfaceOrientation.portrait.rawValue
					forKey: "orientation"
				)
				// Allow the device to lock as normal
				UIApplication.shared.isIdleTimerDisabled = false
			}
		}
	}
}
