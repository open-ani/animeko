import SwiftUI
import UniformTypeIdentifiers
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
	override var preferredStatusBarUpdateAnimation: UIStatusBarAnimation {
		return .slide
	}
	
	override var prefersHomeIndicatorAutoHidden: Bool {
		return MainViewControllerPropertyProvider.shared.prefersHomeIndicatorAutoHidden
	}
}

struct ContentView: View {
	let app: AniIosApplication
	
	var body: some View {
		ComposeView(app: app)
			.ignoresSafeArea(.all)
		// .ignoresSafeArea(.keyboard)
	}
}

@available(iOS 16.0, *)
private final class SubscriptionPasteView: UIView, UIEditMenuInteractionDelegate {
    private let onPaste: (String?) -> Void
    private lazy var editMenu = UIEditMenuInteraction(delegate: self)

    init(onPaste: @escaping (String?) -> Void) {
        self.onPaste = onPaste
        super.init(frame: .zero)
        addInteraction(editMenu)
        pasteConfiguration = UIPasteConfiguration(acceptableTypeIdentifiers: [
            UTType.plainText.identifier, UTType.url.identifier,
        ])
        let configuration = UIPasteControl.Configuration()
        configuration.displayMode = .iconOnly
        let control = UIPasteControl(configuration: configuration)
        control.target = self
        control.frame = bounds
        control.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        addSubview(control)
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) { fatalError() }

    override func paste(itemProviders: [NSItemProvider]) {
        guard let provider = itemProviders.first else { return }
        let type: NSItemProviderReading.Type = provider.canLoadObject(ofClass: NSString.self)
            ? NSString.self : NSURL.self
        provider.loadObject(ofClass: type) { [weak self] item, error in
            let text = (item as? String) ?? (item as? URL)?.absoluteString
            DispatchQueue.main.async { [weak self] in
                guard let self, self.window != nil else { return }
                if error != nil {
                    // 系统可能只允许通过输入框的编辑菜单粘贴，由用户确认。
                    let point = CGPoint(x: self.bounds.midX, y: self.bounds.minY)
                    self.editMenu.presentEditMenu(with: UIEditMenuConfiguration(identifier: nil, sourcePoint: point))
                } else {
                    self.onPaste(text)
                }
            }
        }
    }
}

class SwiftBridgeImpl : ISwiftBridge {
    func createSubscriptionPasteControl(onPaste: @escaping (String?) -> Void) -> UIView? {
        guard #available(iOS 16.0, *) else { return nil }
        return SubscriptionPasteView(onPaste: onPaste)
    }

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
