/*
 * Copyright (C) 2026 OpenAni and contributors.
 * Use of this source code is governed by the GNU AGPLv3 license.
 */

import AVFoundation
import ObjectiveC
import UIKit
import VLCKit
import application

/// VLC owns demuxing, decoding, audio time stretching and the original media buffer.
final class VlcPlayerBridge: NSObject, ISwiftVlcPlayer, VLCMediaPlayerDelegate {
    private static let configureEvents: Void = {
        VLCLibrary.sharedEventsConfiguration = VLCEventsLegacyConfiguration()
    }()
    private static var retainedMediaKey: UInt8 = 0
    private let library: VLCLibrary
    private var player: VLCMediaPlayer
    private let container = VlcVideoView(frame: .zero)
    private var requestedPlay = false
    private var ready = false
    private var closed = false
    private var openError = false
    private var desiredRate: Float = 1
    private var buffering = true
    private var volume: Float = 1
    private var muted = false
    private var aspect = 0
    private var trackIds: [String: Int32] = [:]
    private var pendingSeek: (() -> Void)?
    private var seekTimer: Timer?
    private var observers: [NSObjectProtocol] = []
    private var source: (uri: String, headers: [String: String])?
    private var sourceMedia: VLCMedia?
    private var subtitleDelayMillis: Int64 = 0
    private var previousSnapshotStatus: Int32 = -1

    var view: UIView { container }

    override init() {
        _ = Self.configureEvents
        let library = VLCLibrary(options: [
            "--no-video-title-show", "--network-caching=1000", "--file-caching=1000",
            "--clock-master=audio",
            "--audio-time-stretch", "--no-sub-autodetect-file"
        ])
        self.library = library
        player = VLCMediaPlayer(library: library)
        super.init()
        player.drawable = container.drawable
        container.isUserInteractionEnabled = false
        container.onLayout = { [weak self] in self?.updateVideoLayout() }
        observers.append(NotificationCenter.default.addObserver(
            forName: AVAudioSession.interruptionNotification, object: nil, queue: .main
        ) { [weak self] notification in
            guard self?.source != nil else { return }
            guard let type = notification.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt,
                  type == AVAudioSession.InterruptionType.began.rawValue else { return }
            self?.pause()
        })
        observers.append(NotificationCenter.default.addObserver(
            forName: AVAudioSession.routeChangeNotification, object: nil, queue: .main
        ) { [weak self] notification in
            guard self?.source != nil else { return }
            guard let reason = notification.userInfo?[AVAudioSessionRouteChangeReasonKey] as? UInt,
                  reason == AVAudioSession.RouteChangeReason.oldDeviceUnavailable.rawValue else { return }
            self?.pause()
        })
    }

    func open(uri: String, headers: [String: String], startPositionMillis: Int64, playWhenReady: Bool) {
        stop()
        openError = false
        guard !closed, startPositionMillis == 0, let url = URL(string: uri) else { openError = true; return }
        source = (uri, headers)
        requestedPlay = playWhenReady
        ready = false
        buffering = true
        desiredRate = 1
        trackIds.removeAll()
        previousSnapshotStatus = -1
        // Each input owns its cached state and queued native events.
        player = VLCMediaPlayer(library: library)
        player.delegate = self
        player.drawable = container.drawable
        player.timeChangeUpdateInterval = 0.2
        player.minimalTimePeriod = 200_000
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
        try? AVAudioSession.sharedInstance().setActive(true)
        guard let media = VLCMedia(url: url) else {
            openError = true
            stop()
            return
        }
        for (name, value) in headers {
            switch name.lowercased() {
            case "user-agent": media.addOption(":http-user-agent=\(value)")
            case "referer": media.addOption(":http-referrer=\(value)")
            default: break // Other HTTP headers are handled by the authenticated byte relay.
            }
        }
        if !playWhenReady { media.addOption(":start-paused") }
        sourceMedia = media
        // Queued VLCKit media callbacks read the descriptor's Objective-C user data.
        // Their retained player also owns the media until those callbacks finish.
        objc_setAssociatedObject(player, &Self.retainedMediaKey, media, .OBJC_ASSOCIATION_RETAIN_NONATOMIC)
        player.media = media
        player.play()
        setVolume(volume: volume, muted: muted)
        updateVideoLayout()
        NSLog("Animeko VLC open start=%lld play=%d runtime=%@ changeset=%@",
              startPositionMillis, playWhenReady ? 1 : 0, library.version, library.changeset)
    }

    func snapshot() -> VlcPlaybackSnapshot {
        let state = player.state
        let nativePlaying = player.isPlaying
        if nativePlaying || state == .playing || state == .paused {
            if !ready { container.setNeedsLayout() }
            ready = true
        }
        let status: Int32
        if closed { status = 0 }
        else if openError || state == .error { status = 4 }
        else if source == nil { status = 0 }
        else if ready && state == .stopped && !nativePlaying { status = 3 }
        else { status = ready ? 2 : 1 }
        let stats = sourceMedia?.statistics
        let size = player.videoSize
        let positionMillis = player.time.value?.int64Value ?? 0
        let durationMillis = sourceMedia?.length.value?.int64Value ?? 0
        let audioTracks = player.audioTracks
        let subtitleTracks = player.textTracks
        let audio = tracks(audioTracks)
        let subtitles = tracks(subtitleTracks)
        if status != previousSnapshotStatus {
            NSLog("Animeko VLC snapshot status=%d cachedState=%ld nativePlaying=%d position=%lld duration=%lld",
                  status, state.rawValue, nativePlaying ? 1 : 0, positionMillis, durationMillis)
            previousSnapshotStatus = status
        }
        return VlcPlaybackSnapshot(
            status: status,
            playWhenReady: requestedPlay,
            buffering: state == .opening || buffering,
            positionMillis: positionMillis,
            durationMillis: durationMillis,
            rate: player.rate,
            videoWidth: Int32(size.width), videoHeight: Int32(size.height),
            readBytes: Int64(clamping: stats?.readBytes ?? 0),
            decodedVideoFrames: Int64(clamping: stats?.decodedVideo ?? 0),
            decodedAudioFrames: Int64(clamping: stats?.decodedAudio ?? 0),
            droppedVideoFrames: Int64(clamping: stats?.lostPictures ?? 0),
            droppedAudioBuffers: Int64(clamping: stats?.lostAudioBuffers ?? 0),
            audioTracks: audio,
            subtitleTracks: subtitles,
            selectedAudioTrack: selectedTrack(audioTracks),
            selectedSubtitleTrack: selectedTrack(subtitleTracks),
            nativePlaying: nativePlaying
        )
    }

    func play() {
        guard !closed, source != nil, !requestedPlay else { return }
        requestedPlay = true
        player.play()
        NSLog("Animeko VLC play rate=%.2f position=%lld", player.rate, player.time.value?.int64Value ?? 0)
    }

    func pause() {
        guard !closed, source != nil, requestedPlay else { return }
        requestedPlay = false
        player.pause()
        NSLog("Animeko VLC pause rate=%.2f position=%lld", player.rate, player.time.value?.int64Value ?? 0)
    }

    func stop() {
        finishSeek()
        requestedPlay = false
        ready = false
        buffering = false
        source = nil
        sourceMedia = nil
        player.delegate = nil
        // Drawable detachment drains queued play and pause commands before stopping.
        player.drawable = nil
        player.stop()
    }

    func close() {
        guard !closed else { return }
        closed = true
        stop()
        player.drawable = nil
        container.onLayout = nil
        observers.forEach(NotificationCenter.default.removeObserver)
        observers.removeAll()
        player.videoAspectRatio = nil
    }

    func seekTo(positionMillis: Int64, completion: @escaping () -> Void) {
        finishSeek()
        guard !closed, source != nil else { completion(); return }
        var issued = false
        if ready && player.state == .stopped && !player.isPlaying, let currentSource = source {
            let intent = requestedPlay
            let rate = desiredRate
            open(uri: currentSource.uri, headers: currentSource.headers,
                 startPositionMillis: 0, playWhenReady: false)
            setRate(rate: rate)
            requestedPlay = intent
        }
        pendingSeek = completion
        let started = Date()
        let timer = Timer(timeInterval: 0.05, repeats: true) { [weak self] _ in
            guard let self else { return }
            if !issued && self.player.isSeekable {
                self.player.time = VLCTime(number: NSNumber(value: positionMillis))
                issued = true
            }
            let elapsed = Date().timeIntervalSince(started)
            let position = self.player.time.value?.int64Value ?? 0
            let reached = issued && elapsed >= 0.15 && abs(position - positionMillis) <= 1500
            if self.player.state == .error || elapsed >= 5 || reached {
                NSLog("Animeko VLC seek target=%lld actual=%lld elapsed=%.2f issued=%d",
                      positionMillis, position, elapsed, issued ? 1 : 0)
                if reached && self.requestedPlay && self.player.state == .paused { self.player.play() }
                self.finishSeek()
            }
        }
        seekTimer = timer
        RunLoop.main.add(timer, forMode: .common)
    }

    private func finishSeek() {
        seekTimer?.invalidate()
        seekTimer = nil
        let completion = pendingSeek
        pendingSeek = nil
        completion?()
    }

    func setRate(rate: Float) {
        guard rate != desiredRate else { return }
        desiredRate = rate
        player.rate = rate
        NSLog("Animeko VLC requested rate=%.2f position=%lld", rate, player.time.value?.int64Value ?? 0)
    }

    func setVolume(volume: Float, muted: Bool) {
        self.volume = volume
        self.muted = muted
        player.audio?.volume = Int32((volume * 100).rounded())
        player.audio?.isMuted = muted
    }

    func setAspectRatio(mode: Int32) {
        aspect = Int(mode)
        updateVideoLayout()
    }

    private func updateVideoLayout() {
        let bounds = container.bounds
        guard bounds.width > 0, bounds.height > 0 else { return }
        player.videoAspectRatio = nil
        if aspect == 1 {
            player.videoAspectRatio = "\(Int(bounds.width * 100)):\(Int(bounds.height * 100))"
        }
        var frame = bounds
        let size = player.videoSize
        if aspect == 2, size.width > 0, size.height > 0 {
            let scale = max(bounds.width / size.width, bounds.height / size.height)
            frame = CGRect(x: (bounds.width - size.width * scale) / 2,
                           y: (bounds.height - size.height * scale) / 2,
                           width: size.width * scale, height: size.height * scale)
        }
        container.drawable.frame = frame
    }

    func selectAudioTrack(id: Int32) {
        if id < 0 { player.deselectAllAudioTracks() }
        else { player.audioTracks.first { trackIds[$0.trackId] == id }?.isSelectedExclusively = true }
    }
    func selectSubtitleTrack(id: Int32) {
        if id < 0 { player.deselectAllTextTracks() }
        else { player.textTracks.first { trackIds[$0.trackId] == id }?.isSelectedExclusively = true }
    }
    func setSubtitleDelay(delayMillis: Int64) {
        subtitleDelayMillis = delayMillis
        player.currentVideoSubTitleDelay = Int(clamping: delayMillis * 1000)
    }

    func addSubtitle(uri: String) -> Bool {
        guard let url = URL(string: uri) else { return false }
        return player.addPlaybackSlave(url, type: .subtitle, enforce: false) == 0
    }

    private func tracks(_ tracks: [VLCMediaPlayer.Track]) -> [VlcTrack] {
        tracks.map { track in
            let id = trackIds[track.trackId] ?? Int32(trackIds.count)
            trackIds[track.trackId] = id
            return VlcTrack(id: id, name: track.trackName)
        }
    }

    private func selectedTrack(_ tracks: [VLCMediaPlayer.Track]) -> Int32 {
        guard let track = tracks.first(where: { $0.isSelected }) else { return -1 }
        return trackIds[track.trackId] ?? -1
    }

    func mediaPlayerBufferingChanged(_ progress: Float) {
        guard source != nil else { return }
        buffering = progress < 1
    }

    func mediaPlayerStateChanged(_ newState: VLCMediaPlayerState) {
        guard source != nil else { return }
        if newState == .playing || newState == .paused {
            if !ready { container.setNeedsLayout() }
            ready = true
            player.currentVideoSubTitleDelay = Int(clamping: subtitleDelayMillis * 1000)
            setVolume(volume: volume, muted: muted)
        }
        NSLog("Animeko VLC state=%ld play=%d buffering=%d position=%lld",
              newState.rawValue, requestedPlay ? 1 : 0, buffering ? 1 : 0, player.time.value?.int64Value ?? 0)
    }

    func mediaPlayerRateChanged(_ rate: Float) {
        guard source != nil else { return }
        NSLog("Animeko VLC applied rate=%.2f requested=%.2f", rate, desiredRate)
    }
}

private final class VlcVideoView: UIView {
    let drawable = UIView()
    var onLayout: (() -> Void)?

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = .black
        clipsToBounds = true
        addSubview(drawable)
    }

    required init?(coder: NSCoder) { fatalError("init(coder:) is unavailable") }

    override func layoutSubviews() {
        super.layoutSubviews()
        onLayout?()
    }
}
