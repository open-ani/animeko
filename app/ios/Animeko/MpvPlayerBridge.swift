/*
 * Copyright (C) 2026 OpenAni and contributors.
 * Use of this source code is governed by the GNU AGPLv3 license.
 */

import AVFoundation
import UIKit
import application

final class MpvPlayerBridge: NSObject, ISwiftMpvPlayer {
    private let player = MpvPlayer()
    private var invalidURL = false
    private var closed = false
    private var observers: [NSObjectProtocol] = []

    var view: UIView { player.view }

    override init() {
        super.init()
        player.setApplicationActive(UIApplication.shared.applicationState == .active)
        observers.append(NotificationCenter.default.addObserver(
            forName: UIApplication.willResignActiveNotification, object: nil, queue: .main
        ) { [weak self] _ in
            self?.player.setApplicationActive(false)
        })
        observers.append(NotificationCenter.default.addObserver(
            forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main
        ) { [weak self] _ in
            self?.player.applicationDidEnterBackground()
        })
        observers.append(NotificationCenter.default.addObserver(
            forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main
        ) { [weak self] _ in
            self?.player.setApplicationActive(true)
        })
        observers.append(NotificationCenter.default.addObserver(
            forName: AVAudioSession.interruptionNotification, object: nil, queue: .main
        ) { [weak self] notification in
            guard let type = notification.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt,
                  type == AVAudioSession.InterruptionType.began.rawValue else { return }
            self?.pause()
        })
        observers.append(NotificationCenter.default.addObserver(
            forName: AVAudioSession.routeChangeNotification, object: nil, queue: .main
        ) { [weak self] notification in
            guard let reason = notification.userInfo?[AVAudioSessionRouteChangeReasonKey] as? UInt,
                  reason == AVAudioSession.RouteChangeReason.oldDeviceUnavailable.rawValue else { return }
            self?.pause()
        })
    }

    func open(uri: String, headers: [String: String], playWhenReady: Bool) {
        guard !closed else { return }
        guard let url = URL(string: uri) else {
            stop()
            invalidURL = true
            return
        }
        invalidURL = false
        player.open(url, headers: headers, playWhenReady: playWhenReady)
    }

    func snapshot() -> MpvPlaybackSnapshot {
        let state = player.state
        let audio = state.tracks.filter { $0.type == "audio" }
        let subtitles = state.tracks.filter { $0.type == "sub" }
        return MpvPlaybackSnapshot(
            status: invalidURL ? MpvPlayer.Status.failed.rawValue : state.status.rawValue,
            playWhenReady: player.playWhenReady && !state.paused,
            buffering: state.buffering,
            positionMillis: milliseconds(state.position),
            durationMillis: milliseconds(state.duration),
            rate: Float(state.speed),
            videoWidth: state.width,
            videoHeight: state.height,
            cacheSpeed: state.cacheSpeed,
            droppedVideoFrames: state.droppedFrames,
            audioTracks: audio.map { MpvTrack(id: $0.id, name: $0.name) },
            subtitleTracks: subtitles.map { MpvTrack(id: $0.id, name: $0.name) },
            selectedAudioTrack: audio.first(where: \.selected)?.id ?? -1,
            selectedSubtitleTrack: subtitles.first(where: \.selected)?.id ?? -1
        )
    }

    func play() { if !closed { player.play() } }
    func pause() { player.pause() }
    func stop() { invalidURL = false; player.stop() }
    func close() {
        guard !closed else { return }
        closed = true
        stop()
        observers.forEach(NotificationCenter.default.removeObserver)
        observers.removeAll()
    }

    func seekTo(positionMillis: Int64, completion: @escaping () -> Void) {
        player.seek(to: positionMillis, completion: completion)
    }
    func setRate(rate: Float) { player.setSpeed(rate) }
    func setVolume(volume: Float, muted: Bool) { player.setVolume(volume, muted: muted) }
    func setAspectRatio(mode: Int32) { player.setAspectRatio(mode) }
    func selectAudioTrack(id: Int32) { player.selectAudio(id) }
    func selectSubtitleTrack(id: Int32) { player.selectSubtitle(id) }
    func setSubtitleDelay(delayMillis: Int64) { player.setSubtitleDelay(Double(delayMillis) / 1000) }
    func setSubtitleFontScale(scale: Float) { player.setSubtitleFontScale(scale) }
    func addSubtitle(uri: String) -> Bool { player.addSubtitle(uri) }

    private func milliseconds(_ seconds: Double) -> Int64 {
        guard seconds.isFinite, seconds > 0, seconds < Double(Int64.max) / 1000 else { return 0 }
        return Int64((seconds * 1000).rounded())
    }
}
