/*
 * Copyright (C) 2026 OpenAni and contributors.
 * Use of this source code is governed by the GNU AGPLv3 license.
 */

import AVFoundation
import Libmpv
import QuartzCore
import UIKit

final class MpvPlayer {
    enum Status: Int32 { case idle, opening, ready, ended, failed }

    struct Track {
        let id: Int32
        let type: String
        let name: String
        let selected: Bool
    }

    struct State {
        var status = Status.idle
        var paused = true
        var buffering = false
        var position = 0.0
        var duration = 0.0
        var speed = 1.0
        var width: Int32 = 0
        var height: Int32 = 0
        var cacheSpeed: Int64 = -1
        var droppedFrames: Int64 = 0
        var tracks: [Track] = []
    }

    private struct Seek {
        let position: Int64
        let completion: () -> Void
    }

    let view = UIView()
    private(set) var state = State()
    private(set) var playWhenReady = false
    private var client: OpaquePointer?
    private var surface: MpvMetalView?
    private var timer: Timer?
    private var activeSeek: Seek?
    private var nextSeek: Seek?
    private var sawSeekEvent = false
    private var desiredSpeed: Float = 1
    private var volume: Float = 1
    private var muted = false
    private var aspect: Int32 = 0
    private var subtitleFontScale: Float = 1
    private var applicationActive = true
    private var refreshPausedFrame = false

    init() {
        view.backgroundColor = .black
        view.isUserInteractionEnabled = false
    }

    func open(_ url: URL, headers: [String: String], playWhenReady: Bool) {
        stop()
        state.status = .opening
        self.playWhenReady = playWhenReady
        state.paused = !playWhenReady || !applicationActive
        desiredSpeed = 1
        guard let handle = mpv_create() else {
            state.status = .failed
            return
        }
        client = handle
        let screen = view.window?.screen ?? UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .first { $0.activationState == .foregroundActive && $0.keyWindow != nil }?.screen ?? UIScreen.main
        let image = MpvMetalView(frame: view.bounds, screen: screen)
        image.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        view.addSubview(image)
        surface = image

        var windowID = Int64(Int(bitPattern: Unmanaged.passUnretained(image.metalLayer).toOpaque()))
        let options = [
            ("config", "no"), ("terminal", "no"), ("input-default-bindings", "no"), ("sub-auto", "no"),
            ("sub-use-margins", "no"), ("sub-ass-override", "scale"), ("sub-scale-signs", "no"),
            ("sub-scale", String(subtitleFontScale)),
            ("vo", "gpu-next"), ("gpu-api", "vulkan"), ("gpu-context", "moltenvk"),
            ("hwdec", "auto-safe"), ("ao", "audiounit"), ("hr-seek", "yes"),
            // Limit queued audio at the previous rate and smooth video timing corrections as it drains.
            ("audio-buffer", "0.08"), ("autosync", "30"),
            ("cache", "yes"), ("demuxer-max-bytes", "32MiB"), ("demuxer-max-back-bytes", "32MiB"),
            ("pause", state.paused ? "yes" : "no"), ("idle", "yes"), ("keep-open", "yes"),
        ]
        guard mpv_set_option(handle, "wid", MPV_FORMAT_INT64, &windowID) >= 0,
              options.allSatisfy({ mpv_set_option_string(handle, $0.0, $0.1) >= 0 }),
              mpv_initialize(handle) >= 0 else {
            stop()
            state.status = .failed
            return
        }

        let audio = AVAudioSession.sharedInstance()
        try? audio.setCategory(.playback, mode: .moviePlayback)
        try? audio.setActive(true)
        setVolume(volume, muted: muted)
        setAspectRatio(aspect)
        for property in ["pause", "paused-for-cache", "eof-reached"] {
            mpv_observe_property(handle, 0, property, MPV_FORMAT_FLAG)
        }
        for property in ["time-pos", "duration", "speed", "video-out-params/aspect"] {
            mpv_observe_property(handle, 0, property, MPV_FORMAT_DOUBLE)
        }
        for property in ["width", "height", "cache-speed", "frame-drop-count"] {
            mpv_observe_property(handle, 0, property, MPV_FORMAT_INT64)
        }
        mpv_observe_property(handle, 0, "track-list", MPV_FORMAT_NODE)
        mpv_request_log_messages(handle, "error")
        setHeaders(headers, on: handle)
        timer = Timer(timeInterval: 0.025, repeats: true) { [weak self] _ in self?.readEvents() }
        if let timer { RunLoop.main.add(timer, forMode: .common) }
        if !command(["loadfile", url.absoluteString, "replace"], asyncID: 1) {
            stop()
            state.status = .failed
        }
    }

    func play() {
        playWhenReady = true
        applyPauseState()
    }

    func pause() {
        playWhenReady = false
        applyPauseState()
    }

    func setApplicationActive(_ active: Bool) {
        guard applicationActive != active else { return }
        applicationActive = active
        if playWhenReady { applyPauseState() }
        if active && refreshPausedFrame {
            refreshPausedFrame = false
            if !playWhenReady, state.status == .ready, activeSeek == nil, nextSeek == nil, state.position.isFinite {
                seek(to: Int64(max(0, state.position) * 1_000)) {}
            }
        }
    }

    func applicationDidEnterBackground() {
        refreshPausedFrame = !playWhenReady && state.status == .ready && state.width > 0
    }

    private func applyPauseState() {
        state.paused = !playWhenReady || !applicationActive
        set("pause", state.paused ? "yes" : "no")
    }

    func stop() {
        timer?.invalidate()
        timer = nil
        activeSeek = nil
        nextSeek = nil
        sawSeekEvent = false
        refreshPausedFrame = false
        state = State()
        playWhenReady = false
        let oldSurface = surface
        oldSurface?.removeFromSuperview()
        surface = nil
        if let handle = client {
            client = nil
            // Keep the layer alive until the native video output releases it.
            DispatchQueue.global(qos: .utility).async {
                withExtendedLifetime(oldSurface) { mpv_terminate_destroy(handle) }
            }
        }
    }

    func seek(to position: Int64, completion: @escaping () -> Void) {
        let shouldSchedule = activeSeek == nil && nextSeek == nil
        nextSeek = Seek(position: max(0, position), completion: completion)
        if shouldSchedule {
            // Requests submitted together share the last target before mpv renders a frame.
            DispatchQueue.main.async { [weak self] in self?.startPendingSeek() }
        }
    }

    func setSpeed(_ speed: Float) {
        guard speed.isFinite, speed > 0, speed != desiredSpeed else { return }
        desiredSpeed = speed
        set("speed", String(speed))
    }

    func setVolume(_ value: Float, muted: Bool) {
        volume = value
        self.muted = muted
        set("volume", String(Double(value) * 100))
        set("mute", muted ? "yes" : "no")
    }

    func setAspectRatio(_ mode: Int32) {
        aspect = mode
        surface?.aspectMode = mode
    }

    func selectAudio(_ id: Int32) { set("aid", id >= 0 ? String(id) : "no") }
    func selectSubtitle(_ id: Int32) { set("sid", id >= 0 ? String(id) : "no") }
    func setSubtitleDelay(_ seconds: Double) { set("sub-delay", String(seconds)) }
    func setSubtitleFontScale(_ scale: Float) {
        subtitleFontScale = scale
        set("sub-scale", String(scale))
    }

    func addSubtitle(_ uri: String) -> Bool {
        let path = URL(string: uri).flatMap { $0.isFileURL ? $0.path : nil } ?? uri
        return command(["sub-add", path, "select"])
    }

    private func set(_ property: String, _ value: String) {
        if let client { mpv_set_property_string(client, property, value) }
    }

    private func startPendingSeek() {
        guard activeSeek == nil, let seek = nextSeek else { return }
        nextSeek = nil
        activeSeek = seek
        sawSeekEvent = false
        if !command(["seek", String(Double(seek.position) / 1000), "absolute+exact"], asyncID: 2) {
            finishSeek()
        }
    }

    private func finishSeek() {
        let completion = activeSeek?.completion
        activeSeek = nil
        startPendingSeek()
        completion?()
    }

    private func setHeaders(_ headers: [String: String], on handle: OpaquePointer) {
        let lines = headers.sorted { $0.key < $1.key }.map { "\($0.key): \($0.value)" }
        guard !lines.isEmpty else { return }
        let allocated = lines.map { strdup($0) }
        defer { for pointer in allocated { free(pointer) } }
        var entries = allocated.map { field -> mpv_node in
            var node = mpv_node()
            node.format = MPV_FORMAT_STRING
            node.u.string = field
            return node
        }
        entries.withUnsafeMutableBufferPointer { values in
            var list = mpv_node_list(num: Int32(values.count), values: values.baseAddress, keys: nil)
            withUnsafeMutablePointer(to: &list) { listPointer in
                var node = mpv_node()
                node.format = MPV_FORMAT_NODE_ARRAY
                node.u.list = listPointer
                mpv_set_property(handle, "http-header-fields", MPV_FORMAT_NODE, &node)
            }
        }
    }

    private func command(_ arguments: [String], asyncID: UInt64? = nil) -> Bool {
        guard let client else { return false }
        let allocated = arguments.map { strdup($0) }
        defer { for pointer in allocated { free(pointer) } }
        guard allocated.allSatisfy({ $0 != nil }) else { return false }
        var values = allocated.map { $0.map { UnsafePointer($0) } }
        values.append(nil)
        let result = values.withUnsafeMutableBufferPointer { args in
            if let asyncID { return mpv_command_async(client, asyncID, args.baseAddress) }
            return mpv_command(client, args.baseAddress)
        }
        return result >= 0
    }

    private func readEvents() {
        guard let client else { return }
        while self.client == client, let pointer = mpv_wait_event(client, 0) {
            let event = pointer.pointee
            switch event.event_id {
            case MPV_EVENT_NONE:
                return
            case MPV_EVENT_FILE_LOADED:
                state.status = .ready
            case MPV_EVENT_SEEK:
                if activeSeek != nil { sawSeekEvent = true }
            case MPV_EVENT_PLAYBACK_RESTART:
                if sawSeekEvent {
                    var position = state.position
                    if mpv_get_property(client, "time-pos", MPV_FORMAT_DOUBLE, &position) >= 0 {
                        state.position = position
                    }
                    sawSeekEvent = false
                    finishSeek()
                }
            case MPV_EVENT_COMMAND_REPLY:
                if event.error < 0 {
                    if event.reply_userdata == 1 { state.status = .failed }
                    if event.reply_userdata == 2 { finishSeek() }
                }
            case MPV_EVENT_END_FILE:
                if let end = event.data?.assumingMemoryBound(to: mpv_event_end_file.self).pointee {
                    if end.reason == MPV_END_FILE_REASON_EOF { state.status = .ended }
                    if end.reason == MPV_END_FILE_REASON_ERROR { state.status = .failed }
                }
            case MPV_EVENT_PROPERTY_CHANGE:
                if let property = event.data?.assumingMemoryBound(to: mpv_event_property.self).pointee {
                    read(property)
                }
            case MPV_EVENT_LOG_MESSAGE:
                if let message = event.data?.assumingMemoryBound(to: mpv_event_log_message.self).pointee {
                    // URLs and request headers can contain credentials.
                    let prefix = String(cString: message.prefix)
                    NSLog("Animeko mpv reported an error from %@", prefix)
                }
            default:
                break
            }
        }
    }

    private func read(_ property: mpv_event_property) {
        guard let name = property.name, let data = property.data else { return }
        switch String(cString: name) {
        case "pause": state.paused = data.load(as: Int32.self) != 0
        case "paused-for-cache": state.buffering = data.load(as: Int32.self) != 0
        case "eof-reached":
            if data.load(as: Int32.self) != 0 {
                if state.status == .ready { state.status = .ended }
            } else if state.status == .ended {
                state.status = .ready
            }
        case "time-pos": state.position = data.load(as: Double.self)
        case "duration": state.duration = data.load(as: Double.self)
        case "speed": state.speed = data.load(as: Double.self)
        case "video-out-params/aspect":
            let aspect = data.load(as: Double.self)
            if aspect.isFinite, aspect > 0 { surface?.videoAspect = CGFloat(aspect) }
        case "width": state.width = Int32(clamping: data.load(as: Int64.self))
        case "height": state.height = Int32(clamping: data.load(as: Int64.self))
        case "cache-speed": state.cacheSpeed = data.load(as: Int64.self)
        case "frame-drop-count": state.droppedFrames = data.load(as: Int64.self)
        case "track-list": state.tracks = tracks(from: data.load(as: mpv_node.self))
        default: break
        }
    }

    private func tracks(from root: mpv_node) -> [Track] {
        guard root.format == MPV_FORMAT_NODE_ARRAY, let list = root.u.list?.pointee,
              let rows = list.values else { return [] }
        return (0..<Int(list.num)).compactMap { index in
            let row = rows[index]
            guard row.format == MPV_FORMAT_NODE_MAP, let fields = row.u.list?.pointee,
                  let values = fields.values, let keys = fields.keys else { return nil }
            var id: Int32?
            var type = ""
            var title = ""
            var language = ""
            var selected = false
            for field in 0..<Int(fields.num) {
                guard let key = keys[field] else { continue }
                let value = values[field]
                switch String(cString: key) {
                case "id" where value.format == MPV_FORMAT_INT64: id = Int32(clamping: value.u.int64)
                case "type" where value.format == MPV_FORMAT_STRING: type = String(cString: value.u.string)
                case "title" where value.format == MPV_FORMAT_STRING: title = String(cString: value.u.string)
                case "lang" where value.format == MPV_FORMAT_STRING: language = String(cString: value.u.string)
                case "selected" where value.format == MPV_FORMAT_FLAG: selected = value.u.flag != 0
                default: break
                }
            }
            guard let id else { return nil }
            return Track(id: id, type: type, name: title.isEmpty ? (language.isEmpty ? "#\(id)" : language) : title,
                         selected: selected)
        }
    }
}

private final class MpvMetalView: UIView {
    let metalLayer = CAMetalLayer()
    var videoAspect: CGFloat = 16.0 / 9.0 {
        didSet { if oldValue != videoAspect { setNeedsLayout() } }
    }
    var aspectMode: Int32 = 0 {
        didSet { if oldValue != aspectMode { setNeedsLayout() } }
    }

    init(frame: CGRect, screen: UIScreen) {
        super.init(frame: frame)
        clipsToBounds = true
        // MoltenVK samples the drawable dimensions during video reconfiguration.
        // Scale the fixed render surface in Core Animation for viewport changes.
        let nativeSize = screen.nativeBounds.size
        let size = CGSize(width: max(nativeSize.width, nativeSize.height), height: min(nativeSize.width, nativeSize.height))
        let scale = screen.nativeScale
        metalLayer.bounds = CGRect(x: 0, y: 0, width: size.width / scale, height: size.height / scale)
        metalLayer.contentsScale = scale
        metalLayer.drawableSize = size
        layer.addSublayer(metalLayer)
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) { fatalError("MpvMetalView requires a screen") }

    override func layoutSubviews() {
        super.layoutSubviews()
        guard !bounds.isEmpty else { return }
        let picture = AVMakeRect(aspectRatio: CGSize(width: videoAspect, height: 1), insideRect: metalLayer.bounds)
        let widthScale = bounds.width / picture.width
        let heightScale = bounds.height / picture.height
        let transform: CGAffineTransform
        switch aspectMode {
        case 1:
            transform = CGAffineTransform(scaleX: widthScale, y: heightScale)
        case 2:
            let scale = max(widthScale, heightScale)
            transform = CGAffineTransform(scaleX: scale, y: scale)
        default:
            let scale = min(widthScale, heightScale)
            transform = CGAffineTransform(scaleX: scale, y: scale)
        }
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        metalLayer.position = CGPoint(x: bounds.midX, y: bounds.midY)
        metalLayer.setAffineTransform(transform)
        CATransaction.commit()
    }
}
