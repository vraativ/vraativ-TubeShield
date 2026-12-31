(function () {
    'use strict';

    var bridge = window.TubeShieldBridge || null;

    var DEFAULT_CONFIG = {
        masterEnabled: true,
        blockBanners: true,
        autoSkipAds: true,
        deepJsonStrip: true,
        sponsorBlockEnabled: true,
        backgroundAudio: true,
        hideShorts: false,
        shortsFullscreen: false,
        darkMode: false,
        goldTheme: false,
        liquidGlass: false,
        preferredVideoQuality: 'auto',
        preferredShortsQuality: 'auto',
        defaultPlaybackSpeed: 1.0,
        volumeBoostPercent: 100,
        nativeBoostActive: false,
        audioOnlyMode: false,
        audioOnlyWebFallback: false,
        loopVideo: false,
        animationsEnabled: true,
        cssText: '',
        shortsCssText: '',
        liquidGlassLightCss: '',
        liquidGlassDarkCss: '',
        goldenPremiumCss: '',
        motionCssText: ''
    };

    if (!window.__tubeShieldState) {
        window.__tubeShieldState = {
            config: Object.assign({}, DEFAULT_CONFIG),
            currentVideoId: '',
            lastShortsState: null,
            lastAppliedVideoId: '',
            lastAppliedVideoQuality: '',
            lastAppliedShortsVideoId: '',
            lastAppliedShortsQuality: '',
            segments: [],
            skippedSegmentCooldown: {}, // uuid -> timestampMs
            capturedFormatsByVideoId: {}, // videoId -> array of progressive format objects
            capturedMetaByVideoId: {}, // videoId -> { title, channel, lengthSeconds }
            lastHistoryVideoId: '',
            lastHistoryTitle: '',
            lastHistoryChannel: '',
            lastHistoryReportMs: 0,
            adActive: false,
            adStartMs: 0,
            adEstimatedDuration: 0,
            adSkipTimerId: null,
            adStuckKickCount: 0,
            lastStuckAdKickMs: 0,
            lastSkipAdCallMs: 0,
            adReloadedVideoId: '',
            savedMuted: null,
            savedRate: null,
            lastPlayingState: null,
            lastTitleSent: '',
            appBackgrounded: false,
            appBackgroundedAtMs: 0,
            wasPlayingAtBackground: false,
            userPaused: false,
            resumeAttempts: 0,
            jsonHookInstalled: false,
            visibilityHookInstalled: false,
            navHookInstalled: false,
            observer: null,
            timerId: null,
            toastTimerId: null,
            lastScrollMs: 0,
            lastDomScanMs: 0,
            cachedVideo: null,
            cachedPlayer: null,
            adCheckPending: false,
            scrollHookInstalled: false,
            audioCtx: null,
            boosterNodes: (typeof WeakMap === 'function') ? new WeakMap() : null,
            audioUnlockHookInstalled: false,
            savedScrollByKey: {},
            scrollMemoryLoaded: false,
            lastBrowseKey: '',
            lastScrollSaveMs: 0,
            lastScrollSaveTimer: null,
            lastWasWatchPage: false,
            navLeavingAtMs: 0,
            lastRestoreStartedMs: 0,
            scrollRestoring: false,
            scrollRestoreToken: 0,
            scrollRestoreTimers: [],
            lastTrackedUrl: ''
        };
    }

    var state = window.__tubeShieldState;

    function safeCall(fn) {
        try {
            return fn();
        } catch (_e) {
            return undefined;
        }
    }

    function applyConfig(newConfig) {
        if (newConfig && typeof newConfig === 'object') {
            state.config = Object.assign({}, state.config, newConfig);
        }
        window.__tubeShieldBgEnabled = !!state.config.backgroundAudio;
        window.__tubeShieldDeepJsonStrip = !!(state.config.masterEnabled && state.config.deepJsonStrip);
        syncYouTubeTheme(!!state.config.darkMode);
        syncLiquidGlassCss();
        syncGoldenThemeCss();
        syncMotionCss();
        syncCosmeticCss();
        syncShortsVisibility();
        syncShortsChromeMode();
        syncAudioOnlyState();
        applyPlaybackPrefsToVideo();
        injectInYouTubeQualityControls();
        if (state.config.backgroundAudio) {
            installBackgroundVisibilityHook();
        }
        // Always hook player responses so progressive MP4 formats are captured for the Download button
        installJsonStripper();
        captureFormatsFromPlayerResponse(window.ytInitialPlayerResponse);
        if (state.config.masterEnabled && state.config.deepJsonStrip) {
            stripGlobalPlayerObjects();
        }
        if (state.config.masterEnabled && state.config.blockBanners) {
            countHiddenBanners();
        }
        checkVideoId(true);
    }

    window.__tubeShieldUpdateConfig = function (jsonConfig) {
        safeCall(function () {
            var parsed = typeof jsonConfig === 'string' ? JSON.parse(jsonConfig) : jsonConfig;
            applyConfig(parsed);
        });
    };

    window.__tubeShieldOnAppBackgrounded = function (isBackground) {
        safeCall(function () {
            var video = getMainVideo();
            if (isBackground) {
                state.appBackgrounded = true;
                state.appBackgroundedAtMs = Date.now();
                state.resumeAttempts = 0;
                state.wasPlayingAtBackground = !!(video && !video.paused && !video.ended);
                if (state.wasPlayingAtBackground) {
                    state.userPaused = false;
                }
            } else {
                state.appBackgrounded = false;
                state.wasPlayingAtBackground = false;
                state.resumeAttempts = 0;
            }
        });
    };

    window.__tubeShieldSetPlaying = function (shouldPlay) {
        safeCall(function () {
            var video = getMainVideo();
            if (!video) return;
            if (shouldPlay) {
                state.userPaused = false;
                state.wasPlayingAtBackground = true;
                state.resumeAttempts = 0;
                var p = video.play();
                if (p && typeof p.catch === 'function') p.catch(function () {});
            } else {
                state.userPaused = true;
                state.wasPlayingAtBackground = false;
                video.pause();
            }
            setTimeout(checkPlaybackState, 80);
        });
    };

    window.__tubeShieldGetVideoAspect = function () {
        var video = getMainVideo();
        if (video && video.videoWidth > 0 && video.videoHeight > 0) {
            return String(video.videoWidth / video.videoHeight);
        }
        return '';
    };

    window.__tubeShieldSetVideoZoom = function (scale, panXRatio, panYRatio) {
        var ok = false;
        safeCall(function () {
            var video = getMainVideo();
            if (!video) return;

            var s = Number(scale);
            var px = Number(panXRatio) || 0;
            var py = Number(panYRatio) || 0;
            if (!isFinite(s) || s <= 1.005) {
                video.style.removeProperty('transform');
                video.style.removeProperty('transform-origin');
                video.style.removeProperty('will-change');
                video.style.removeProperty('transition');
                ok = true;
                return;
            }

            var pctX = (px * 100).toFixed(2);
            var pctY = (py * 100).toFixed(2);
            video.style.setProperty('transition', 'none', 'important');
            video.style.setProperty('transform-origin', 'center center', 'important');
            video.style.setProperty('will-change', 'transform', 'important');
            video.style.setProperty(
                'transform',
                'scale(' + s.toFixed(4) + ') translate3d(' + pctX + '%, ' + pctY + '%, 0)',
                'important'
            );

            // Keep zoomed video clipped inside player box without affecting controls overlay
            var container = video.closest('.html5-video-container');
            if (container && container.style) {
                container.style.setProperty('overflow', 'visible', 'important');
            }
            var player = video.closest('#movie_player, .html5-video-player');
            if (player && player.style) {
                player.style.setProperty('overflow', 'hidden', 'important');
            }
            ok = true;
        });
        return ok ? 'ok' : 'none';
    };

    window.__tubeShieldResetViewport = function () {
        safeCall(function () {
            if (!state.scrollRestoring &&
                (window.scrollX !== 0 || (document.documentElement && document.documentElement.scrollLeft !== 0))) {
                window.scrollTo(0, window.scrollY || 0);
            }
            if (document.documentElement) {
                document.documentElement.scrollLeft = 0;
            }
            if (document.body) {
                document.body.scrollLeft = 0;
            }
            window.dispatchEvent(new Event('resize'));
        });
    };

    // ---- Shorts Quality Controls ----
    function isShortsUrl(urlStr) {
        try {
            var u = new URL(urlStr || window.location.href);
            return /\/shorts(?:\/|$|\?)/.test(u.pathname);
        } catch (_e) {
            return false;
        }
    }

    function getActivePlayer() {
        var candidates = [
            document.getElementById('shorts-player'),
            document.getElementById('movie_player')
        ];
        var extra = document.querySelectorAll('.html5-video-player');
        for (var k = 0; k < extra.length; k++) {
            candidates.push(extra[k]);
        }
        for (var i = 0; i < candidates.length; i++) {
            var p = candidates[i];
            if (p && (typeof p.setPlaybackQualityRange === 'function' || typeof p.setPlaybackQuality === 'function')) {
                return p;
            }
        }
        return null;
    }

    function applyShortsQualityInternal(qualityId) {
        var target = (qualityId || 'auto').toLowerCase().trim();
        var applied = false;
        safeCall(function () {
            var player = getActivePlayer();
            if (!player) return;

            if (target === 'auto') {
                if (typeof player.setPlaybackQualityRange === 'function') {
                    // Restore adaptive range across all available levels
                    var levels = (typeof player.getAvailableQualityLevels === 'function')
                        ? player.getAvailableQualityLevels()
                        : [];
                    var filtered = Array.isArray(levels) ? levels.filter(function (l) { return l && l !== 'auto'; }) : [];
                    if (filtered.length >= 2) {
                        player.setPlaybackQualityRange(filtered[filtered.length - 1], filtered[0]);
                    } else {
                        player.setPlaybackQualityRange('tiny', 'highres');
                    }
                }
                if (typeof player.setPlaybackQuality === 'function') {
                    player.setPlaybackQuality('auto');
                }
                applied = true;
                return;
            }

            // Pick requested quality or closest available level on the active Short/Video
            var levelsAvail = (typeof player.getAvailableQualityLevels === 'function')
                ? player.getAvailableQualityLevels()
                : [];
            if (!Array.isArray(levelsAvail) || levelsAvail.length === 0) {
                return;
            }
            var chosen = target;
            if (levelsAvail.indexOf(target) === -1) {
                var rankOrder = ['highres', 'hd2160', 'hd1440', 'hd1080', 'hd720', 'large', 'medium', 'small', 'tiny'];
                var targetIdx = rankOrder.indexOf(target);
                var fallback = '';
                for (var r = targetIdx >= 0 ? targetIdx : 0; r < rankOrder.length; r++) {
                    if (levelsAvail.indexOf(rankOrder[r]) !== -1) {
                        fallback = rankOrder[r];
                        break;
                    }
                }
                if (!fallback) {
                    for (var u = 0; u < levelsAvail.length; u++) {
                        if (levelsAvail[u] && levelsAvail[u] !== 'auto') {
                            fallback = levelsAvail[u];
                            break;
                        }
                    }
                }
                if (fallback) chosen = fallback;
            }

            if (typeof player.setPlaybackQualityRange === 'function') {
                player.setPlaybackQualityRange(chosen, chosen);
            }
            if (typeof player.setPlaybackQuality === 'function') {
                player.setPlaybackQuality(chosen);
            }
            applied = true;
        });
        return applied;
    }

    function formatQualityShortLabel(qualityId) {
        var map = {
            auto: 'Auto',
            highres: '4K+',
            hd2160: '2160p',
            hd1440: '1440p',
            hd1080: '1080p',
            hd720: '720p',
            large: '480p',
            medium: '360p',
            small: '240p',
            tiny: '144p'
        };
        var k = String(qualityId || 'auto').toLowerCase().trim();
        return map[k] || 'Auto';
    }

    function getQualityInfoInternal(isShortsMode) {
        var isShorts = typeof isShortsMode === 'boolean' ? isShortsMode : isShortsUrl(window.location.href);
        var info = {
            isShorts: isShorts,
            current: 'auto',
            preferred: isShorts
                ? (state.config.preferredShortsQuality || 'auto')
                : (state.config.preferredVideoQuality || 'auto'),
            available: []
        };
        safeCall(function () {
            var player = getActivePlayer();
            if (!player) return;

            if (typeof player.getPlaybackQuality === 'function') {
                info.current = player.getPlaybackQuality() || 'auto';
            }

            if (typeof player.getAvailableQualityData === 'function') {
                var data = player.getAvailableQualityData();
                if (Array.isArray(data) && data.length > 0) {
                    for (var i = 0; i < data.length; i++) {
                        var item = data[i];
                        if (item && item.quality && item.quality !== 'auto') {
                            info.available.push({
                                id: String(item.quality).toLowerCase(),
                                label: String(item.qualityLabel || item.quality)
                            });
                        }
                    }
                }
            }

            if (info.available.length === 0 && typeof player.getAvailableQualityLevels === 'function') {
                var levels = player.getAvailableQualityLevels();
                if (Array.isArray(levels)) {
                    for (var j = 0; j < levels.length; j++) {
                        var lvl = levels[j];
                        if (lvl && lvl !== 'auto') {
                            info.available.push({ id: String(lvl).toLowerCase(), label: '' });
                        }
                    }
                }
            }
        });
        return JSON.stringify(info);
    }

    window.__tubeShieldApplyVideoQuality = function (qualityId) {
        var q = (qualityId || 'auto').toLowerCase().trim();
        state.config.preferredVideoQuality = q;
        state.lastAppliedVideoId = '';
        state.lastAppliedVideoQuality = q;
        var ok = applyShortsQualityInternal(q);
        if (ok) {
            state.lastAppliedVideoId = extractVideoId(window.location.href);
        }
        updateInYouTubeQualityLabels();
        return ok ? 'ok' : 'pending';
    };

    window.__tubeShieldApplyShortsQuality = function (qualityId) {
        var q = (qualityId || 'auto').toLowerCase().trim();
        state.config.preferredShortsQuality = q;
        state.lastAppliedShortsVideoId = '';
        state.lastAppliedShortsQuality = q;
        var ok = applyShortsQualityInternal(q);
        if (ok) {
            state.lastAppliedShortsVideoId = extractVideoId(window.location.href);
        }
        updateInYouTubeQualityLabels();
        return ok ? 'ok' : 'pending';
    };

    window.__tubeShieldGetQualityInfo = function (isShortsMode) {
        return getQualityInfoInternal(isShortsMode);
    };

    window.__tubeShieldGetShortsQualityInfo = function () {
        return getQualityInfoInternal(true);
    };

    function ensureAudioUnlockHook() {
        if (state.audioUnlockHookInstalled) return;
        state.audioUnlockHookInstalled = true;
        var resumeIfNeeded = function () {
            safeCall(function () {
                if (state.audioCtx && state.audioCtx.state === 'suspended') {
                    state.audioCtx.resume();
                }
            });
        };
        document.addEventListener('touchstart', resumeIfNeeded, { passive: true, capture: true });
        document.addEventListener('touchend', resumeIfNeeded, { passive: true, capture: true });
        document.addEventListener('click', resumeIfNeeded, { passive: true, capture: true });
    }

    function canAttachWebAudioSafely(video) {
        if (!video) return false;
        var src = video.currentSrc || video.src || '';
        if (!src) return false;
        // MSE blob URLs (standard YouTube watch & Shorts) are same-origin and never CORS-silenced.
        if (src.indexOf('blob:') === 0) return true;
        if (src.indexOf(window.location.origin) === 0) return true;
        if (video.crossOrigin && video.crossOrigin.toLowerCase() === 'anonymous') return true;
        return false;
    }

    function computeWebAudioGain(percent) {
        if (percent <= 100) return 1.0;
        // Perceptual curve: 100% -> 1.0x (0 dB), 200% -> 3.0x (~+9.5 dB)
        return 1.0 + ((percent - 100) / 100.0) * 2.0;
    }

    function applyVolumeBoostToVideo(video) {
        safeCall(function () {
            if (!video) return;
            var pct = Number(state.config.volumeBoostPercent);
            if (!isFinite(pct)) pct = 100;
            pct = Math.max(100, Math.min(200, Math.round(pct)));
            // Avoid double-boosting when Android's native LoudnessEnhancer is handling the boost.
            var useWebAudioBoost = !state.config.nativeBoostActive && pct > 100;
            var gainVal = useWebAudioBoost ? computeWebAudioGain(pct) : 1.0;

            var existingNodes = state.boosterNodes ? state.boosterNodes.get(video) : null;
            if (!existingNodes) {
                // Zero overhead & zero risk when boost is Off or native LoudnessEnhancer is active
                if (!useWebAudioBoost) return;
                if (!state.boosterNodes) return;
                var AudioCtx = window.AudioContext || window.webkitAudioContext;
                if (!AudioCtx) return;
                if (!canAttachWebAudioSafely(video)) return;

                if (!state.audioCtx) {
                    state.audioCtx = new AudioCtx();
                }
                var ctx = state.audioCtx;
                var source = ctx.createMediaElementSource(video);
                // Gentle sub-bass filter below phone speaker cutoff to preserve headroom for vocals/music.
                var highpass = ctx.createBiquadFilter();
                highpass.type = 'highpass';
                highpass.frequency.value = 40;
                highpass.Q.value = 0.707;

                var gainNode = ctx.createGain();
                gainNode.gain.value = 1.0;

                // Transparent peak limiter (only catches true peaks near 0 dBFS so loudness isn't squashed).
                var limiter = ctx.createDynamicsCompressor();
                limiter.threshold.value = -1.5;
                limiter.knee.value = 6;
                limiter.ratio.value = 10;
                limiter.attack.value = 0.002;
                limiter.release.value = 0.12;

                source.connect(highpass);
                highpass.connect(gainNode);
                gainNode.connect(limiter);
                limiter.connect(ctx.destination);

                existingNodes = {
                    ctx: ctx,
                    source: source,
                    highpass: highpass,
                    gain: gainNode,
                    limiter: limiter
                };
                state.boosterNodes.set(video, existingNodes);

                var resumeHandler = function () {
                    safeCall(function () {
                        if (existingNodes.ctx && existingNodes.ctx.state === 'suspended') {
                            existingNodes.ctx.resume();
                        }
                    });
                };
                video.addEventListener('play', resumeHandler, { passive: true });
                video.addEventListener('playing', resumeHandler, { passive: true });
                ensureAudioUnlockHook();
            }

            var actx = existingNodes.ctx;
            var now = actx.currentTime;
            if (actx.state === 'suspended') {
                actx.resume();
            }

            // Smooth exponential ramps avoid clicks/pops while dragging the slider.
            existingNodes.gain.gain.setTargetAtTime(gainVal, now, 0.03);
            if (useWebAudioBoost) {
                existingNodes.highpass.frequency.setTargetAtTime(40, now, 0.03);
                existingNodes.limiter.threshold.setTargetAtTime(-1.5, now, 0.03);
                existingNodes.limiter.knee.setTargetAtTime(6, now, 0.03);
                existingNodes.limiter.ratio.setTargetAtTime(10, now, 0.03);
            } else {
                existingNodes.highpass.frequency.setTargetAtTime(10, now, 0.03);
                existingNodes.limiter.threshold.setTargetAtTime(0, now, 0.03);
                existingNodes.limiter.knee.setTargetAtTime(0, now, 0.03);
                existingNodes.limiter.ratio.setTargetAtTime(1, now, 0.03);
            }
        });
    }

    function isNativeAudioOnlyActive() {
        return !!state.config.audioOnlyMode && !state.config.audioOnlyWebFallback;
    }

    function silenceAllWebVideos() {
        safeCall(function () {
            var videos = document.querySelectorAll('video');
            for (var i = 0; i < videos.length; i++) {
                var v = videos[i];
                if (!v) continue;
                if (!v.muted) v.muted = true;
                if (!v.paused) {
                    try { v.pause(); } catch (_e) {}
                }
            }
        });
    }

    function installAudioOnlyGuard() {
        if (state.audioOnlyGuardInstalled) return;
        state.audioOnlyGuardInstalled = true;
        var guardEvents = ['play', 'playing', 'loadedmetadata', 'loadeddata', 'canplay', 'volumechange'];
        var enforce = function (e) {
            if (!isNativeAudioOnlyActive()) return;
            var el = e && e.target;
            if (!el || el.tagName !== 'VIDEO') return;
            if (!el.muted) el.muted = true;
            if (!el.paused) {
                try { el.pause(); } catch (_err) {}
            }
        };
        for (var i = 0; i < guardEvents.length; i++) {
            document.addEventListener(guardEvents[i], enforce, true);
        }
    }

    function ensureAudioOnlyCover(show) {
        var existingCover = document.getElementById('ts-audio-cover');
        if (!show) {
            if (existingCover && existingCover.parentNode) {
                existingCover.parentNode.removeChild(existingCover);
            }
            return;
        }
        var container = document.getElementById('player-container-id');
        if (!container) return;
        if (!existingCover) {
            existingCover = document.createElement('div');
            existingCover.id = 'ts-audio-cover';
            existingCover.innerHTML =
                '<div class="ts-audio-eq"><span></span><span></span><span></span></div>' +
                '<div class="ts-audio-copy">' +
                '<div class="ts-audio-title">Audio-Only Mode</div>' +
                '<div class="ts-audio-sub">Full Data Saver · Zero video downloaded</div>' +
                '</div>';
            container.appendChild(existingCover);
        }
    }

    function syncAudioOnlyState() {
        safeCall(function () {
            var styleId = 'tubeshield-data-saver-css';
            var existing = document.getElementById(styleId);
            if (state.config.audioOnlyMode) {
                if (document.documentElement) {
                    document.documentElement.setAttribute('data-ts-audio-only', 'true');
                }
                var css = [
                    'ytm-video-preview-renderer, .ytp-storyboard-framepreview, .ytp-tooltip-bg { display: none !important; }',
                    'html[data-ts-audio-only="true"] .html5-video-player video, html[data-ts-audio-only="true"] #shorts-player video, html[data-ts-audio-only="true"] ytm-reel-video-renderer video { visibility: hidden !important; opacity: 0 !important; }',
                    'html[data-ts-audio-only="true"] #player-container-id { position: relative !important; height: 112px !important; min-height: 112px !important; max-height: 112px !important; overflow: hidden !important; background: linear-gradient(135deg, #071b15 0%, #050c09 55%, #0c221b 100%) !important; }',
                    'html[data-ts-gold="true"][data-ts-audio-only="true"] #player-container-id { background: linear-gradient(135deg, #1d1507 0%, #090704 55%, #241908 100%) !important; }',
                    'html[data-ts-audio-only="true"] #player-container-id #movie_player { opacity: 0 !important; pointer-events: none !important; }',
                    '@keyframes tsEqDance { 0%, 100% { transform: scaleY(0.35); } 50% { transform: scaleY(1); } }',
                    '#ts-audio-cover { position: absolute; inset: 0; z-index: 45; display: flex; align-items: center; justify-content: center; gap: 12px; padding: 12px 16px; pointer-events: none; font-family: -apple-system, BlinkMacSystemFont, Roboto, sans-serif; }',
                    '#ts-audio-cover .ts-audio-eq { display: flex; align-items: flex-end; gap: 3px; height: 22px; }',
                    '#ts-audio-cover .ts-audio-eq span { width: 4px; height: 22px; border-radius: 99px; background: #10b981; transform-origin: bottom center; animation: tsEqDance 0.9s ease-in-out infinite; }',
                    '#ts-audio-cover .ts-audio-eq span:nth-child(2) { animation-delay: 0.18s; }',
                    '#ts-audio-cover .ts-audio-eq span:nth-child(3) { animation-delay: 0.36s; }',
                    'html[data-ts-gold="true"] #ts-audio-cover .ts-audio-eq span { background: #f5c542; }',
                    '#ts-audio-cover .ts-audio-title { color: #ecfdf5; font-size: 14px; font-weight: 700; letter-spacing: 0.01em; }',
                    '#ts-audio-cover .ts-audio-sub { color: #6ee7b7; font-size: 11px; font-weight: 500; margin-top: 2px; }',
                    'html[data-ts-gold="true"] #ts-audio-cover .ts-audio-title { color: #fff3c4; }',
                    'html[data-ts-gold="true"] #ts-audio-cover .ts-audio-sub { color: #f5c542; }',
                    /* Hide ghost Open App button on mobile web header when Data Saver is on */
                    'html[data-ts-audio-only="true"] ytm-mobile-topbar-renderer .topbar-menu-button-open-app-button, html[data-ts-audio-only="true"] a.topbar-menu-button-open-app-button { display: none !important; }'
                ].join('\n');
                if (!existing) {
                    existing = document.createElement('style');
                    existing.id = styleId;
                    existing.type = 'text/css';
                    var parent = document.head || document.documentElement;
                    if (parent) parent.appendChild(existing);
                }
                if (existing.textContent !== css) {
                    existing.textContent = css;
                }
                ensureAudioOnlyCover(true);
                installAudioOnlyGuard();
                if (isNativeAudioOnlyActive()) {
                    silenceAllWebVideos();
                } else {
                    applyShortsQualityInternal('tiny');
                }
            } else {
                ensureAudioOnlyCover(false);
                if (document.documentElement) {
                    document.documentElement.removeAttribute('data-ts-audio-only');
                }
                if (existing && existing.parentNode) {
                    existing.parentNode.removeChild(existing);
                }
            }
        });
    }

    window.__tubeShieldSetAudioOnly = function (enabled, webFallback) {
        state.config.audioOnlyMode = !!enabled;
        state.config.audioOnlyWebFallback = !!webFallback;
        syncAudioOnlyState();
        if (!enabled) {
            safeCall(function () {
                var v = getMainVideo();
                if (v) v.muted = false;
            });
        }
        return 'ok';
    };

    window.__tubeShieldGetCurrentMeta = function () {
        var vid = state.currentVideoId || extractVideoId(window.location.href);
        var isShort = isShortsUrl(window.location.href);
        var meta = extractBestVideoMeta(vid, isShort);
        var video = getMainVideo();
        var pos = (video && isFinite(video.currentTime) && video.currentTime > 0) ? Math.floor(video.currentTime) : 0;
        var dur = (video && isFinite(video.duration) && video.duration > 0) ? Math.floor(video.duration) : meta.lengthSeconds;
        return JSON.stringify({
            videoId: vid || '',
            title: meta.title || '',
            channel: meta.channel || '',
            isShort: !!isShort,
            positionSeconds: pos,
            durationSeconds: dur
        });
    };

    window.__tubeShieldGetRelatedVideos = function () {
        var currentId = state.currentVideoId || extractVideoId(window.location.href) || '';
        var seen = {};
        if (currentId) seen[currentId] = true;
        var out = [];
        safeCall(function () {
            var links = document.querySelectorAll(
                'ytm-compact-video-renderer a[href*="/watch?v="], ' +
                'ytm-video-with-context-renderer a[href*="/watch?v="], ' +
                'ytm-item-section-renderer a[href*="/watch?v="]'
            );
            for (var i = 0; i < links.length && out.length < 20; i++) {
                var a = links[i];
                var href = a.getAttribute('href') || '';
                var m = href.match(/[?&]v=([A-Za-z0-9_-]{11})/);
                if (!m) continue;
                var id = m[1];
                if (seen[id]) continue;
                var card = a.closest('ytm-compact-video-renderer, ytm-video-with-context-renderer, ytm-media-item') || a;
                var titleEl = card.querySelector('.media-item-headline, h3, h4, .compact-media-item-headline');
                var title = (titleEl && titleEl.textContent ? titleEl.textContent : (a.getAttribute('title') || a.textContent || '')).replace(/\s+/g, ' ').trim();
                if (!title || title.length < 2) continue;
                var chEl = card.querySelector('.compact-media-item-byline, .subhead, ytm-badge-and-byline-renderer');
                var channel = (chEl && chEl.textContent ? chEl.textContent : '').replace(/\s+/g, ' ').trim();
                seen[id] = true;
                out.push({
                    videoId: id,
                    title: title.slice(0, 120),
                    channel: channel.slice(0, 80)
                });
            }
        });
        return JSON.stringify(out);
    };

    function applyPlaybackPrefsToVideo() {
        safeCall(function () {
            if (isNativeAudioOnlyActive()) {
                silenceAllWebVideos();
                return;
            }
            var video = getMainVideo();
            if (!video) return;
            if (!state.config.audioOnlyMode && video.preload !== 'auto') {
                video.preload = 'auto';
            }
            var desiredLoop = !!state.config.loopVideo;
            if (video.loop !== desiredLoop) {
                video.loop = desiredLoop;
            }
            if (!state.adActive) {
                var speed = Number(state.config.defaultPlaybackSpeed);
                if (isFinite(speed) && speed >= 0.25 && speed <= 2.5 && Math.abs(video.playbackRate - speed) > 0.01) {
                    video.playbackRate = speed;
                }
            }
            applyVolumeBoostToVideo(video);
        });
    }

    window.__tubeShieldSetNativeBoostActive = function (active) {
        state.config.nativeBoostActive = !!active;
        var video = getMainVideo();
        if (video) {
            applyVolumeBoostToVideo(video);
        }
        return 'ok';
    };

    window.__tubeShieldSetVolumeBoost = function (percent) {
        var p = Number(percent);
        if (!isFinite(p)) p = 100;
        p = Math.max(100, Math.min(200, Math.round(p)));
        state.config.volumeBoostPercent = p;
        var video = getMainVideo();
        if (video) {
            applyVolumeBoostToVideo(video);
        }
        return 'ok';
    };

    window.__tubeShieldSetPlaybackSpeed = function (speed) {
        var s = Number(speed);
        if (!isFinite(s) || s < 0.25 || s > 2.5) s = 1.0;
        state.config.defaultPlaybackSpeed = s;
        if (state.adActive) {
            state.savedRate = s;
        }
        applyPlaybackPrefsToVideo();
        return 'ok';
    };

    window.__tubeShieldSetLoopEnabled = function (enabled) {
        state.config.loopVideo = !!enabled;
        applyPlaybackPrefsToVideo();
        return 'ok';
    };

    function syncMotionCss() {
        var styleId = 'tubeshield-motion-css';
        var existing = document.getElementById(styleId);
        var cssText = state.config.motionCssText || '';
        // Always keep base pill styling when motionCssText exists; disable animations if toggled off.
        if (cssText) {
            if (!existing) {
                existing = document.createElement('style');
                existing.id = styleId;
                existing.type = 'text/css';
                var parent = document.head || document.documentElement;
                if (parent) parent.appendChild(existing);
            }
            var targetText = state.config.animationsEnabled
                ? cssText
                : cssText + '\n.ts-reveal-pending { opacity: 1 !important; transform: none !important; }\n* { animation-duration: 0.001ms !important; transition-duration: 0.001ms !important; }';
            if (existing.textContent !== targetText) {
                existing.textContent = targetText;
            }
            if (!state.config.animationsEnabled) {
                var pending = document.querySelectorAll('.ts-reveal-pending');
                for (var p = 0; p < pending.length; p++) {
                    pending[p].classList.remove('ts-reveal-pending');
                    pending[p].classList.add('ts-reveal-in');
                }
            }
        } else if (existing && existing.parentNode) {
            existing.parentNode.removeChild(existing);
        }
    }

    function updateInYouTubeQualityLabels() {
        safeCall(function () {
            var isShorts = isShortsUrl(window.location.href);
            var vidLabel = formatQualityShortLabel(state.config.preferredVideoQuality);
            var shortsLabel = formatQualityShortLabel(state.config.preferredShortsQuality);
            var pill = document.querySelector('[data-ts-quality-pill="1"]');
            if (pill) {
                var span = pill.querySelector('.ts-q-text');
                if (span) span.textContent = 'Quality · ' + vidLabel + ' ▾';
            }
            var menuRow = document.querySelector('[data-ts-quality-menu="1"]');
            if (menuRow) {
                var titleSpan = menuRow.querySelector('.ts-q-menu-title');
                var badgeSpan = menuRow.querySelector('.ts-yt-quality-menu-badge');
                if (titleSpan) titleSpan.textContent = isShorts ? 'Shorts Quality (TubeShield)' : 'Video Quality (TubeShield)';
                if (badgeSpan) badgeSpan.textContent = isShorts ? shortsLabel : vidLabel;
            }
        });
    }

    function injectInYouTubeQualityControls() {
        safeCall(function () {
            var isShorts = isShortsUrl(window.location.href);
            var vid = extractVideoId(window.location.href);

            // 1. Inline Quality pill inside YouTube Watch video action bar (never overlaps video)
            if (!isShorts && vid) {
                var actionBar = document.querySelector('.slim-video-action-bar-actions');
                if (actionBar && !actionBar.querySelector('[data-ts-quality-pill="1"]')) {
                    var btn = document.createElement('button');
                    btn.type = 'button';
                    btn.className = 'ts-yt-quality-pill';
                    btn.setAttribute('data-ts-quality-pill', '1');
                    var dot = document.createElement('span');
                    dot.className = 'ts-dot';
                    var text = document.createElement('span');
                    text.className = 'ts-q-text';
                    text.textContent = 'Quality · ' + formatQualityShortLabel(state.config.preferredVideoQuality) + ' ▾';
                    btn.appendChild(dot);
                    btn.appendChild(text);
                    btn.addEventListener('click', function (ev) {
                        ev.preventDefault();
                        ev.stopPropagation();
                        if (bridge && bridge.onOpenQualityPicker) {
                            bridge.onOpenQualityPicker(false);
                        }
                    });
                    actionBar.appendChild(btn);
                }
            }

            // 2. Separate Quality row inside YouTube's open Settings / More popup menus
            var menus = document.querySelectorAll('ytm-menu-popup-renderer, tp-yt-paper-listbox, ytm-action-sheet-renderer .action-sheet-list');
            for (var i = 0; i < menus.length; i++) {
                var menu = menus[i];
                if (menu.querySelector('[data-ts-quality-menu="1"]')) continue;
                var row = document.createElement('button');
                row.type = 'button';
                row.className = 'ts-yt-quality-menu-item';
                row.setAttribute('data-ts-quality-menu', '1');
                var label = document.createElement('span');
                label.className = 'ts-q-menu-title';
                label.textContent = isShorts ? 'Shorts Quality (TubeShield)' : 'Video Quality (TubeShield)';
                var badge = document.createElement('span');
                badge.className = 'ts-yt-quality-menu-badge';
                badge.textContent = formatQualityShortLabel(
                    isShorts ? state.config.preferredShortsQuality : state.config.preferredVideoQuality
                );
                row.appendChild(label);
                row.appendChild(badge);
                row.addEventListener('click', function (ev) {
                    ev.preventDefault();
                    ev.stopPropagation();
                    if (bridge && bridge.onOpenQualityPicker) {
                        bridge.onOpenQualityPicker(isShortsUrl(window.location.href));
                    }
                });
                menu.insertBefore(row, menu.firstChild);
            }

            updateInYouTubeQualityLabels();
        });
    }

    var SHORTS_CHROME_CSS =
        'html[data-ts-shorts="true"] ytm-mobile-topbar-renderer,' +
        'html[data-ts-shorts="true"] ytm-mobile-topbar-renderer::after,' +
        'html[data-ts-shorts="true"] #header-bar,' +
        'html[data-ts-shorts="true"] header.mobile-topbar-header,' +
        'html[data-ts-shorts="true"] .mobile-topbar-header,' +
        'html[data-ts-shorts="true"] .mobile-topbar-header-background,' +
        'html[data-ts-shorts="true"] ytm-app > .header-bar {' +
        '  display: none !important;' +
        '  height: 0 !important;' +
        '  min-height: 0 !important;' +
        '  max-height: 0 !important;' +
        '  overflow: hidden !important;' +
        '  visibility: hidden !important;' +
        '  pointer-events: none !important;' +
        '}' +
        'html[data-ts-shorts="true"] ytm-app {' +
        '  --ytm-header-bar-height: 0px !important;' +
        '  padding-top: 0 !important;' +
        '  margin-top: 0 !important;' +
        '}' +
        'html[data-ts-shorts="true"] #app,' +
        'html[data-ts-shorts="true"] #page-manager,' +
        'html[data-ts-shorts="true"] ytm-shorts-page,' +
        'html[data-ts-shorts="true"] .page-container,' +
        'html[data-ts-shorts="true"] ytm-reel-video-renderer {' +
        '  padding-top: 0 !important;' +
        '  margin-top: 0 !important;' +
        '}' +
        'html[data-ts-shorts="true"] ytm-shorts-page,' +
        'html[data-ts-shorts="true"] ytm-reel-video-renderer,' +
        'html[data-ts-shorts="true"] .reel-video-in-sequence {' +
        '  height: 100vh !important;' +
        '  height: 100dvh !important;' +
        '}' +
        /* Clean distraction-free Shorts Fullscreen: hide Like, Dislike, Comment, Share, Subscribe, Channel, Title, Sound & 3-dot menu */
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-pivot-bar-renderer {' +
        '  display: none !important;' +
        '  height: 0 !important;' +
        '}' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-shorts-page,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-reel-video-renderer,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] .reel-video-in-sequence,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] #player-container-id,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] .player-container {' +
        '  background: #000000 !important;' +
        '  padding-bottom: 0 !important;' +
        '  margin-bottom: 0 !important;' +
        '}' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-reel-player-overlay-renderer,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] reel-player-overlay-renderer,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] reel-player-overlay-view-model,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-shorts-player-overlay-renderer,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-shorts-overlay-renderer,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-reel-player-header-renderer,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] reel-player-header-renderer,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-shorts-player-controls,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-shorts-page-header-renderer,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] shorts-page-header-renderer,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-reel-action-bar-view-model,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] reel-action-bar-view-model,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-reel-channel-bar-view-model,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] yt-reel-channel-bar-view-model,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] reel-channel-bar-view-model,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-reel-metapanel-view-model,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] yt-reel-metapanel-view-model,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] reel-metapanel-view-model,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-reel-sound-metadata-view-model,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] yt-reel-sound-metadata-view-model,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] reel-sound-metadata-view-model,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] shorts-video-title-view-model,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-reel-pivot-renderer,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-subscribe-button-renderer,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-like-button-view-model,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] like-button-view-model,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-overlay-button-view-model,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] overlay-button-view-model,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-reel-video-renderer ytm-menu-renderer,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-reel-video-renderer .reel-player-overlay-actions,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-reel-video-renderer .reel-player-overlay-main-content,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-reel-video-renderer .reel-player-header-actions,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-reel-video-renderer .reel-player-header-content,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-reel-video-renderer .shorts-action-bar,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-reel-video-renderer .shorts-overlay,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-reel-video-renderer .overlay-metadata,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-reel-video-renderer .player-controls-top,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-reel-video-renderer .player-controls-content,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-reel-video-renderer .bottom-gradient,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-reel-video-renderer .top-gradient,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-reel-video-renderer .reel-player-gradient,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-reel-video-renderer .player-overlay-scrim,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-reel-video-renderer [class*="gradient-scrim"],' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-reel-video-renderer [class*="reel-player-overlay"],' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-reel-video-renderer [class*="shorts-player-controls"],' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-reel-video-renderer [class*="action-bar"],' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-reel-video-renderer [class*="channel-bar"],' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-reel-video-renderer [class*="sound-metadata"],' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-reel-video-renderer [class*="metapanel"],' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-shorts-page button[aria-label*="More" i],' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-shorts-page button[aria-label*="menu" i],' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-reel-video-renderer button[aria-label*="More" i],' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-reel-video-renderer button[aria-label*="menu" i],' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-reel-player-overlay-renderer::before,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-reel-player-overlay-renderer::after,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] reel-player-overlay-renderer::before,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] reel-player-overlay-renderer::after {' +
        '  opacity: 0 !important;' +
        '  visibility: hidden !important;' +
        '  pointer-events: none !important;' +
        '  background: none !important;' +
        '}' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-shorts-page video,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] ytm-reel-video-renderer video,' +
        'html[data-ts-shorts="true"][data-ts-shorts-fullscreen="true"] #shorts-player video {' +
        '  opacity: 1 !important;' +
        '  visibility: visible !important;' +
        '  pointer-events: auto !important;' +
        '}';

    function syncShortsChromeMode(isShortsOverride) {
        var isShorts = (typeof isShortsOverride === 'boolean')
            ? isShortsOverride
            : isShortsUrl(window.location.href);
        var styleId = 'tubeshield-shorts-chrome-css';
        var existing = document.getElementById(styleId);
        if (!existing) {
            existing = document.createElement('style');
            existing.id = styleId;
            existing.type = 'text/css';
            existing.textContent = SHORTS_CHROME_CSS;
            var parent = document.head || document.documentElement;
            if (parent) parent.appendChild(existing);
        } else if (existing.textContent !== SHORTS_CHROME_CSS) {
            existing.textContent = SHORTS_CHROME_CSS;
        }
        if (document.documentElement) {
            if (isShorts) {
                document.documentElement.setAttribute('data-ts-shorts', 'true');
                if (state.config.shortsFullscreen) {
                    document.documentElement.setAttribute('data-ts-shorts-fullscreen', 'true');
                } else {
                    document.documentElement.removeAttribute('data-ts-shorts-fullscreen');
                }
            } else {
                document.documentElement.removeAttribute('data-ts-shorts');
                document.documentElement.removeAttribute('data-ts-shorts-fullscreen');
            }
        }
    }

    window.__tubeShieldSetShortsFullscreen = function (enabled) {
        state.config.shortsFullscreen = !!enabled;
        syncShortsChromeMode();
    };

    function maybeAutoApplyShortsQuality() {
        var isShorts = isShortsUrl(window.location.href);
        syncShortsChromeMode(isShorts);
        if (isShorts !== state.lastShortsState) {
            state.lastShortsState = isShorts;
            if (bridge && bridge.onShortsModeChanged) {
                bridge.onShortsModeChanged(isShorts);
            }
        }
        var vid = extractVideoId(window.location.href);
        if (!vid) return;

        if (state.config.audioOnlyMode) {
            if (state.config.audioOnlyWebFallback) {
                applyShortsQualityInternal('tiny');
            }
            return;
        }

        var readyVid = getMainVideo();
        if (state.adActive || !readyVid || readyVid.paused || readyVid.currentTime < 0.8) {
            return;
        }

        if (isShorts) {
            var shortsPref = (state.config.preferredShortsQuality || 'auto').toLowerCase();
            if (shortsPref !== 'auto' &&
                (vid !== state.lastAppliedShortsVideoId || shortsPref !== state.lastAppliedShortsQuality)) {
                if (applyShortsQualityInternal(shortsPref)) {
                    state.lastAppliedShortsVideoId = vid;
                    state.lastAppliedShortsQuality = shortsPref;
                }
            }
        } else {
            var videoPref = (state.config.preferredVideoQuality || 'auto').toLowerCase();
            if (videoPref !== 'auto' &&
                (vid !== state.lastAppliedVideoId || videoPref !== state.lastAppliedVideoQuality)) {
                if (applyShortsQualityInternal(videoPref)) {
                    state.lastAppliedVideoId = vid;
                    state.lastAppliedVideoQuality = videoPref;
                }
            }
        }
    }

    function syncYouTubeTheme(isDark) {
        safeCall(function () {
            window.__tubeShieldDarkMode = !!isDark;
            if (typeof window.__tubeShieldNotifyColorScheme === 'function') {
                window.__tubeShieldNotifyColorScheme(!!isDark);
            }

            var root = document.documentElement;
            if (!root) return;
            if (isDark) {
                root.setAttribute('dark', 'true');
                root.style.colorScheme = 'dark';
            } else {
                root.removeAttribute('dark');
                root.style.colorScheme = 'light';
            }

            var metaTheme = document.querySelector('meta[name="theme-color"]');
            if (metaTheme) {
                metaTheme.setAttribute('content', isDark ? '#0F0F0F' : '#FFFFFF');
            }

            var metaScheme = document.querySelector('meta[name="color-scheme"]');
            if (!metaScheme && document.head) {
                metaScheme = document.createElement('meta');
                metaScheme.setAttribute('name', 'color-scheme');
                document.head.appendChild(metaScheme);
            }
            if (metaScheme) {
                metaScheme.setAttribute('content', isDark ? 'dark' : 'light');
            }

            // Detect if YouTube SSR served the wrong #c3-css theme (e.g. stale PREF=f6=400 cookie)
            // and do a single safe reload so YouTube renders its true native Light/Dark CSS.
            if (document.body && typeof getComputedStyle === 'function' && /(^|\.)youtube\.com$/i.test(location.hostname)) {
                var bg = (getComputedStyle(root).backgroundColor || '').replace(/\s+/g, '');
                var bodyBg = (getComputedStyle(document.body).backgroundColor || '').replace(/\s+/g, '');
                var isRenderedDark = (bg === 'rgb(15,15,15)' || bg === 'rgb(0,0,0)' ||
                    bodyBg === 'rgb(15,15,15)' || bodyBg === 'rgb(0,0,0)');
                var isRenderedLight = (bg === 'rgb(255,255,255)' || bodyBg === 'rgb(255,255,255)');
                var mismatch = (!isDark && isRenderedDark) || (isDark && isRenderedLight);
                var key = '__tsThemeReloaded_' + (isDark ? 'dark' : 'light');
                if (mismatch && !sessionStorage.getItem(key)) {
                    sessionStorage.setItem(key, '1');
                    // Preserve existing client-side PREF params while updating f6 theme bit
                    var desiredF6 = isDark ? '400' : '80000';
                    var prefMatch = (document.cookie || '').match(/(?:^|;\s*)PREF=([^;]*)/);
                    var params = [];
                    if (prefMatch && prefMatch[1]) {
                        var parts = prefMatch[1].split('&');
                        for (var pIdx = 0; pIdx < parts.length; pIdx++) {
                            var part = parts[pIdx];
                            if (part && part.indexOf('f6=') !== 0) params.push(part);
                        }
                    }
                    params.push('f6=' + desiredF6);
                    document.cookie = 'PREF=' + params.join('&') + '; domain=.youtube.com; path=/; secure; max-age=31536000';
                    setTimeout(function () {
                        if (typeof window.__tubeShieldAllowFreshHome === 'function') {
                            window.__tubeShieldAllowFreshHome();
                        }
                        location.reload();
                    }, 80);
                }
            }
        });
    }

    window.__tubeShieldSetTheme = function (isDark) {
        state.config.darkMode = !!isDark;
        safeCall(function () {
            sessionStorage.removeItem('__tsThemeReloaded_light');
            sessionStorage.removeItem('__tsThemeReloaded_dark');
        });
        syncYouTubeTheme(!!isDark);
        syncLiquidGlassCss();
    };

    function syncLiquidGlassCss() {
        var styleId = 'tubeshield-liquid-glass-css';
        var existing = document.getElementById(styleId);
        var enabled = !!state.config.liquidGlass;
        var cssText = state.config.darkMode
            ? state.config.liquidGlassDarkCss
            : state.config.liquidGlassLightCss;

        if (enabled && cssText) {
            if (!existing) {
                existing = document.createElement('style');
                existing.id = styleId;
                existing.type = 'text/css';
                var parent = document.head || document.documentElement;
                if (parent) parent.appendChild(existing);
            }
            if (existing.textContent !== cssText) {
                existing.textContent = cssText;
            }
            if (document.documentElement) {
                document.documentElement.setAttribute('data-ts-liquid-glass', state.config.darkMode ? 'dark' : 'light');
            }
        } else {
            if (existing && existing.parentNode) {
                existing.parentNode.removeChild(existing);
            }
            if (document.documentElement) {
                document.documentElement.removeAttribute('data-ts-liquid-glass');
            }
        }
    }

    function syncGoldenThemeCss() {
        var styleId = 'tubeshield-gold-css';
        var existing = document.getElementById(styleId);
        var enabled = !!state.config.goldTheme;
        var cssText = state.config.goldenPremiumCss || '';

        if (enabled && cssText) {
            if (!existing) {
                existing = document.createElement('style');
                existing.id = styleId;
                existing.type = 'text/css';
                var parent = document.head || document.documentElement;
                if (parent) parent.appendChild(existing);
            }
            if (existing.textContent !== cssText) {
                existing.textContent = cssText;
            }
            if (document.documentElement) {
                document.documentElement.setAttribute('data-ts-gold', 'true');
            }
        } else {
            if (existing && existing.parentNode) {
                existing.parentNode.removeChild(existing);
            }
            if (document.documentElement) {
                document.documentElement.removeAttribute('data-ts-gold');
            }
        }
    }

    window.__tubeShieldSetGoldTheme = function (enabled) {
        state.config.goldTheme = !!enabled;
        syncGoldenThemeCss();
    };

    window.__tubeShieldSetSegments = function (videoId, segmentsJson) {
        safeCall(function () {
            if (videoId && videoId !== state.currentVideoId) return;
            var parsed = typeof segmentsJson === 'string' ? JSON.parse(segmentsJson) : segmentsJson;
            state.segments = Array.isArray(parsed) ? parsed : [];
        });
    };

    function syncCosmeticCss() {
        var styleId = 'tubeshield-cosmetic-css';
        var existing = document.getElementById(styleId);
        var shouldInject = state.config.masterEnabled && state.config.blockBanners && state.config.cssText;

        if (shouldInject) {
            if (!existing) {
                existing = document.createElement('style');
                existing.id = styleId;
                existing.type = 'text/css';
                var parent = document.head || document.documentElement;
                if (parent) parent.appendChild(existing);
            }
            if (existing.textContent !== state.config.cssText) {
                existing.textContent = state.config.cssText;
            }
        } else {
            if (existing && existing.parentNode) {
                existing.parentNode.removeChild(existing);
            }
            safeCall(function () {
                var hidden = document.querySelectorAll('[data-ts-ad-hidden="1"]');
                for (var i = 0; i < hidden.length; i++) {
                    hidden[i].removeAttribute('data-ts-ad-hidden');
                }
            });
        }
    }

    function syncShortsVisibility() {
        var styleId = 'tubeshield-hide-shorts-css';
        var existing = document.getElementById(styleId);
        var shouldHide = !!state.config.hideShorts;

        if (shouldHide && state.config.shortsCssText) {
            if (!existing) {
                existing = document.createElement('style');
                existing.id = styleId;
                existing.type = 'text/css';
                var parent = document.head || document.documentElement;
                if (parent) parent.appendChild(existing);
            }
            if (existing.textContent !== state.config.shortsCssText) {
                existing.textContent = state.config.shortsCssText;
            }
        } else if (existing && existing.parentNode) {
            existing.parentNode.removeChild(existing);
        }

        // JS fallback for older WebViews lacking CSS :has() support
        safeCall(function () {
            var tabs = document.querySelectorAll('ytm-pivot-bar-item-renderer');
            for (var i = 0; i < tabs.length; i++) {
                var tab = tabs[i];
                var label = (tab.textContent || '').trim().toLowerCase();
                if (label === 'shorts') {
                    if (shouldHide) {
                        if (!tab.hasAttribute('data-ts-shorts-hidden')) {
                            tab.setAttribute('data-ts-shorts-hidden', tab.style.display || '');
                        }
                        tab.style.setProperty('display', 'none', 'important');
                    } else if (tab.hasAttribute('data-ts-shorts-hidden')) {
                        tab.style.display = tab.getAttribute('data-ts-shorts-hidden') || '';
                        tab.removeAttribute('data-ts-shorts-hidden');
                    }
                }
            }

            var shelves = document.querySelectorAll('ytm-reel-shelf-renderer, ytd-reel-shelf-renderer');
            for (var j = 0; j < shelves.length; j++) {
                var shelf = shelves[j];
                if (shouldHide) {
                    if (!shelf.hasAttribute('data-ts-shorts-hidden')) {
                        shelf.setAttribute('data-ts-shorts-hidden', shelf.style.display || '');
                    }
                    shelf.style.setProperty('display', 'none', 'important');
                } else if (shelf.hasAttribute('data-ts-shorts-hidden')) {
                    shelf.style.display = shelf.getAttribute('data-ts-shorts-hidden') || '';
                    shelf.removeAttribute('data-ts-shorts-hidden');
                }
            }
        });
    }

    function installBackgroundVisibilityHook() {
        if (state.visibilityHookInstalled || window.__tubeShieldBgDocStartInstalled) return;
        state.visibilityHookInstalled = true;

        safeCall(function () {
            var proto = Document.prototype;
            var origHidden = Object.getOwnPropertyDescriptor(proto, 'hidden');
            var origVisState = Object.getOwnPropertyDescriptor(proto, 'visibilityState');
            var origWebkitHidden = Object.getOwnPropertyDescriptor(proto, 'webkitHidden');
            var origWebkitVisState = Object.getOwnPropertyDescriptor(proto, 'webkitVisibilityState');

            Object.defineProperty(proto, 'hidden', {
                configurable: true,
                get: function () {
                    if (state.config.backgroundAudio) return false;
                    return origHidden && origHidden.get ? origHidden.get.call(this) : false;
                }
            });

            Object.defineProperty(proto, 'visibilityState', {
                configurable: true,
                get: function () {
                    if (state.config.backgroundAudio) return 'visible';
                    return origVisState && origVisState.get ? origVisState.get.call(this) : 'visible';
                }
            });

            if (origWebkitHidden) {
                Object.defineProperty(proto, 'webkitHidden', {
                    configurable: true,
                    get: function () {
                        if (state.config.backgroundAudio) return false;
                        return origWebkitHidden.get ? origWebkitHidden.get.call(this) : false;
                    }
                });
            }

            if (origWebkitVisState) {
                Object.defineProperty(proto, 'webkitVisibilityState', {
                    configurable: true,
                    get: function () {
                        if (state.config.backgroundAudio) return 'visible';
                        return origWebkitVisState.get ? origWebkitVisState.get.call(this) : 'visible';
                    }
                });
            }

            var origHasFocus = proto.hasFocus;
            proto.hasFocus = function () {
                if (state.config.backgroundAudio) return true;
                return origHasFocus ? origHasFocus.call(this) : true;
            };

            var blockIfBg = function (ev) {
                if (state.config.backgroundAudio) {
                    ev.stopImmediatePropagation();
                    if (typeof ev.stopPropagation === 'function') ev.stopPropagation();
                }
            };
            ['visibilitychange', 'webkitvisibilitychange', 'freeze'].forEach(function (name) {
                document.addEventListener(name, blockIfBg, true);
                window.addEventListener(name, blockIfBg, true);
            });
            window.addEventListener('blur', function (ev) {
                if (state.config.backgroundAudio && ev && ev.target === window) {
                    ev.stopImmediatePropagation();
                }
            }, true);
        });
    }

    var AD_SLOT_SELECTORS = [
        'ytm-promoted-sparkles-web-renderer',
        'ytm-promoted-sparkles-text-search-renderer',
        'ytm-promoted-video-renderer',
        'ytm-compact-promoted-video-renderer',
        'ytm-sparkles-web-renderer',
        'ytm-statement-banner-renderer',
        'ytm-companion-ad-renderer',
        'ytm-in-feed-ad-layout-renderer',
        'in-feed-ad-layout-renderer',
        'ytm-ad-slot-renderer',
        'ytm-carousel-ad-renderer',
        'ytm-square-ad-renderer',
        'ytm-channel-ad-renderer',
        'ytm-brand-video-shelf-renderer',
        'ytm-brand-video-singleton-renderer',
        'ytm-feed-ad-metadata-view-model',
        'feed-ad-metadata-view-model',
        'ad-avatar-lockup-view-model',
        'ad-badge-view-model',
        'ytm-video-display-button-group-renderer',
        'ytm-video-display-billboard-expandable-video-renderer',
        'ytm-video-display-full-buttoned-short-renderer',
        'ytd-ad-slot-renderer',
        'ytd-in-feed-ad-layout-renderer',
        'ytd-display-ad-renderer',
        'ytd-banner-promo-renderer',
        'ytd-promoted-sparkles-web-renderer',
        'ytd-promoted-video-renderer',
        'ad-slot-renderer',
        '#masthead-ad',
        '#player-ads',
        '.ytp-ad-overlay-container'
    ].join(',');

    var FEED_CARD_SELECTORS = [
        'ytm-rich-item-renderer',
        'ytm-video-with-context-renderer',
        'ytm-media-item',
        'ytm-compact-video-renderer',
        'ytd-rich-item-renderer',
        'ytd-video-renderer'
    ].join(',');

    var AD_CHILD_HINT_SELECTORS = [
        'ad-slot-renderer',
        'ytm-ad-slot-renderer',
        'in-feed-ad-layout-renderer',
        'ytm-in-feed-ad-layout-renderer',
        'feed-ad-metadata-view-model',
        'ytm-feed-ad-metadata-view-model',
        'ad-avatar-lockup-view-model',
        'ad-badge-view-model',
        '.badge-style-type-ad',
        '.ytm-badge-and-byline-ad-badge',
        'a[href*="googleadservices.com"]',
        'a[href*="doubleclick.net"]',
        'a[href*="/pagead/"]',
        'a[href*="/aclk?"]'
    ].join(',');

    var SPONSORED_BADGE_EXACT_RE = /^(?:sponsored|ad|प्रायोजित|विज्ञापन)$/i;
    var SPONSORED_BYLINE_PREFIX_RE = /^(?:sponsored|प्रायोजित|विज्ञापन)\s*[·•|:\-]/i;

    function isFeedCardSponsored(card) {
        if (!card || !card.querySelector) return false;
        if (card.querySelector(AD_CHILD_HINT_SELECTORS)) {
            return true;
        }
        var badges = card.querySelectorAll(
            'ytm-badge-supported-renderer, badge-shape, .ad-badge, .ytm-badge-and-byline-renderer span, ' +
            '.ytm-badge-and-byline-item-byline, .media-item-metadata span, span.yt-core-attributed-string, ' +
            'div.yt-core-attributed-string, [role="text"], b, strong'
        );
        for (var i = 0; i < badges.length && i < 40; i++) {
            var node = badges[i];
            if (node.closest && node.closest('h3, h4, .media-item-headline, .video-title, #video-title')) {
                continue;
            }
            var txt = (node.textContent || '').replace(/\u00a0/g, ' ').replace(/\s+/g, ' ').trim();
            if (!txt || txt.length > 64) continue;
            if (SPONSORED_BADGE_EXACT_RE.test(txt) || SPONSORED_BYLINE_PREFIX_RE.test(txt)) {
                return true;
            }
        }
        return false;
    }

    function hideSponsoredFeedCards() {
        var newlyHidden = 0;
        var cards = document.querySelectorAll(FEED_CARD_SELECTORS);
        for (var i = 0; i < cards.length; i++) {
            var card = cards[i];
            if (card.parentElement && card.parentElement.closest && card.parentElement.closest('[data-ts-ad-hidden="1"]')) {
                continue;
            }
            var sponsored = isFeedCardSponsored(card);
            var isHidden = card.getAttribute('data-ts-ad-hidden') === '1';
            if (sponsored) {
                if (!isHidden) {
                    card.setAttribute('data-ts-ad-hidden', '1');
                }
                if (!card.getAttribute('data-ts-counted')) {
                    card.setAttribute('data-ts-counted', '1');
                    newlyHidden++;
                }
            } else if (isHidden) {
                // YouTube recycled this DOM slot for a normal video — unhide cleanly
                card.removeAttribute('data-ts-ad-hidden');
            }
        }
        return newlyHidden;
    }

    function countHiddenBanners() {
        if (!state.config.masterEnabled || !state.config.blockBanners) return;
        safeCall(function () {
            var nodes = document.querySelectorAll(AD_SLOT_SELECTORS);
            var newlyHidden = 0;
            var sampleTag = '';
            for (var i = 0; i < nodes.length; i++) {
                var el = nodes[i];
                if (!el.getAttribute('data-ts-counted')) {
                    el.setAttribute('data-ts-counted', '1');
                    newlyHidden++;
                    if (!sampleTag) {
                        sampleTag = (el.tagName || 'ad').toLowerCase();
                    }
                }
            }
            var sponsoredCount = hideSponsoredFeedCards();
            if (sponsoredCount > 0) {
                newlyHidden += sponsoredCount;
                if (!sampleTag) {
                    sampleTag = 'sponsored feed ad';
                }
            }
            if (newlyHidden > 0 && bridge && bridge.onBannersHidden) {
                bridge.onBannersHidden(newlyHidden, 'Hidden ' + sampleTag);
            }
        });
    }

    // ---- Deep Player JSON Ad Stripping ----
    var AD_KEYS = ['adPlacements', 'playerAds', 'adSlots', 'adBreakUrl'];
    var NO_AD_PARAMS = 'eAFgAQ';
    var noAdFallbackIds = {};

    function getNetPath(url) {
        if (!url || typeof url !== 'string') return '';
        var q = url.indexOf('?');
        var base = q !== -1 ? url.slice(0, q) : url;
        var idx = base.indexOf('/youtubei/');
        if (idx !== -1) return base.slice(idx);
        return base.length > 64 ? base.slice(base.length - 64) : base;
    }

    function recordNetLog(entry) {
        try {
            if (!Array.isArray(window.__tsNetLog)) {
                window.__tsNetLog = [];
            }
            window.__tsNetLog.push(entry);
            if (window.__tsNetLog.length > 10) {
                window.__tsNetLog.shift();
            }
        } catch (_e) {}
    }

    function isMwebClient(clientName) {
        return clientName === 'MWEB' || clientName === 2;
    }

    function isWebOrMwebClient(clientName) {
        return clientName === 'MWEB' || clientName === 'WEB' || clientName === 2 || clientName === 1;
    }

    function decodeBodySync(body) {
        if (body === undefined || body === null) return { str: '', bt: 'none' };
        if (typeof body === 'string') return { str: body, bt: 'str' };
        try {
            if (typeof ArrayBuffer !== 'undefined') {
                if (body instanceof ArrayBuffer) {
                    if (typeof TextDecoder === 'function') {
                        return { str: new TextDecoder('utf-8').decode(new Uint8Array(body)), bt: 'ab' };
                    }
                    return { str: '', bt: 'ab_nodec' };
                }
                if (typeof ArrayBuffer.isView === 'function' && ArrayBuffer.isView(body)) {
                    if (typeof TextDecoder === 'function') {
                        return { str: new TextDecoder('utf-8').decode(body), bt: 'u8' };
                    }
                    return { str: '', bt: 'u8_nodec' };
                }
            }
            if (typeof Blob !== 'undefined' && body instanceof Blob) return { str: '', bt: 'blob' };
            if (typeof URLSearchParams !== 'undefined' && body instanceof URLSearchParams) return { str: '', bt: 'usp' };
            if (typeof FormData !== 'undefined' && body instanceof FormData) return { str: '', bt: 'fd' };
            if (typeof ReadableStream !== 'undefined' && body instanceof ReadableStream) return { str: '', bt: 'rs' };
        } catch (_e) {}
        return { str: '', bt: typeof body };
    }

    function bytesToHex(bytes, maxLen) {
        if (!bytes) return '';
        var n = Math.min(bytes.length || 0, maxLen || 8);
        var out = '';
        for (var i = 0; i < n; i++) {
            var h = bytes[i].toString(16);
            out += (h.length < 2 ? '0' + h : h);
        }
        return out;
    }

    function stripJsonPrefix(str) {
        if (typeof str !== 'string') return '';
        var s = str;
        if (s.charCodeAt(0) === 0xFEFF) {
            s = s.slice(1);
        }
        if (s.indexOf(")]}'") === 0) {
            var nl = s.indexOf('\n');
            if (nl !== -1) s = s.slice(nl + 1);
        }
        return s;
    }

    function decodeBytesMaybeCompressed(arrayBuf, contentEncoding) {
        try {
            var bytes = new Uint8Array(arrayBuf);
            var enc = (contentEncoding || '').toLowerCase();
            var isGzip = (bytes.length >= 2 && bytes[0] === 0x1f && bytes[1] === 0x8b) || enc.indexOf('gzip') !== -1;
            var isDeflate = !isGzip && enc.indexOf('deflate') !== -1;
            var hex = bytesToHex(bytes, 8);
            var len = bytes.length;
            if ((isGzip || isDeflate) && typeof DecompressionStream === 'function' && typeof Response === 'function' && typeof Blob === 'function') {
                var fmt = isGzip ? 'gzip' : 'deflate';
                var ds = new DecompressionStream(fmt);
                var stream = new Blob([bytes]).stream().pipeThrough(ds);
                return new Response(stream).text().then(function (txt) {
                    return { ok: true, str: stripJsonPrefix(txt), enc: fmt, len: len, hex: hex };
                }).catch(function (e) {
                    return { ok: false, str: '', enc: fmt, len: len, hex: hex, err: String(e && e.message || e).slice(0, 24) };
                });
            }
            if (enc.indexOf('br') !== -1) {
                return Promise.resolve({ ok: false, str: '', enc: 'br', len: len, hex: hex, err: 'br_unsupported' });
            }
            if (typeof TextDecoder === 'function') {
                return Promise.resolve({ ok: true, str: stripJsonPrefix(new TextDecoder('utf-8').decode(bytes)), enc: enc || 'plain', len: len, hex: hex });
            }
            return Promise.resolve({ ok: false, str: '', enc: enc || 'nodec', len: len, hex: hex, err: 'no_decoder' });
        } catch (e) {
            return Promise.resolve({ ok: false, str: '', enc: '', len: 0, hex: '', err: String(e && e.message || e).slice(0, 24) });
        }
    }

    function stripContentLength(headers, alsoStripEncoding) {
        if (!headers) return headers;
        try {
            if (typeof Headers !== 'undefined' && headers instanceof Headers) {
                var h = new Headers(headers);
                h.delete('content-length');
                if (alsoStripEncoding) h.delete('content-encoding');
                return h;
            }
            if (typeof headers === 'object' && !Array.isArray(headers)) {
                var out = {};
                var keys = Object.keys(headers);
                for (var i = 0; i < keys.length; i++) {
                    var lk = keys[i].toLowerCase();
                    if (lk !== 'content-length' && (!alsoStripEncoding || lk !== 'content-encoding')) {
                        out[keys[i]] = headers[keys[i]];
                    }
                }
                return out;
            }
        } catch (_e) {}
        return headers;
    }

    var nativeRequestUrlGetter = null;
    try {
        if (typeof Request !== 'undefined' && Request.prototype) {
            var reqUrlDesc = Object.getOwnPropertyDescriptor(Request.prototype, 'url');
            if (reqUrlDesc && typeof reqUrlDesc.get === 'function') {
                nativeRequestUrlGetter = reqUrlDesc.get;
            }
        }
    } catch (_e) {}

    function extractUrlString(input) {
        if (typeof input === 'string') return input;
        if (!input) return '';
        try {
            if (typeof Request !== 'undefined' && input instanceof Request && nativeRequestUrlGetter) {
                return nativeRequestUrlGetter.call(input) || '';
            }
            if (typeof input.href === 'string') return input.href;
            if (typeof URL !== 'undefined' && input instanceof URL) return input.href;
            if (typeof input.url === 'string') return input.url;
        } catch (_e) {}
        return '';
    }

    function parseJsonWithXssi(rawText, parseFn) {
        var prefix = '';
        var body = rawText;
        if (typeof rawText === 'string' && rawText.indexOf(")]}'") === 0) {
            var nl = rawText.indexOf('\n');
            if (nl !== -1) {
                prefix = rawText.slice(0, nl + 1);
                body = rawText.slice(nl + 1);
            }
        }
        return {
            prefix: prefix,
            data: parseFn(body)
        };
    }

    function stripMuteOnStart(obj) {
        if (!obj || typeof obj !== 'object') return false;
        var pc = obj.playerConfig;
        if (pc && typeof pc === 'object' && pc.audioConfig && typeof pc.audioConfig === 'object') {
            if (Object.prototype.hasOwnProperty.call(pc.audioConfig, 'muteOnStart')) {
                delete pc.audioConfig.muteOnStart;
                return true;
            }
        }
        return false;
    }

    function stripAdFields(obj, depth) {
        if (!obj || typeof obj !== 'object') return false;
        var d = depth || 0;
        if (d > 5) return false;
        var stripped = false;
        if (Array.isArray(obj)) {
            var len = Math.min(obj.length, 16);
            for (var a = 0; a < len; a++) {
                if (obj[a] && typeof obj[a] === 'object' && stripAdFields(obj[a], d + 1)) {
                    stripped = true;
                }
            }
            return stripped;
        }
        for (var i = 0; i < AD_KEYS.length; i++) {
            var key = AD_KEYS[i];
            if (Object.prototype.hasOwnProperty.call(obj, key) && obj[key]) {
                if (Array.isArray(obj[key]) && obj[key].length > 0) {
                    obj[key] = [];
                    stripped = true;
                } else if (!Array.isArray(obj[key])) {
                    delete obj[key];
                    stripped = true;
                }
            }
        }
        if (stripMuteOnStart(obj)) {
            stripped = true;
        }
        if (obj.playerResponse && typeof obj.playerResponse === 'object' && obj.playerResponse !== obj) {
            if (stripAdFields(obj.playerResponse, d + 1)) {
                stripped = true;
            }
        }
        if (obj.response && typeof obj.response === 'object' && obj.response !== obj && obj.response.playerResponse) {
            if (stripAdFields(obj.response.playerResponse, d + 1)) {
                stripped = true;
            }
        }
        if (obj.args && typeof obj.args === 'object' && obj.args.raw_player_response && typeof obj.args.raw_player_response === 'object') {
            if (stripAdFields(obj.args.raw_player_response, d + 1)) {
                stripped = true;
            }
        }
        if (obj.endpoint && obj.endpoint.watchEndpoint && obj.endpoint.watchEndpoint.unserializedPrefetchData &&
            obj.endpoint.watchEndpoint.unserializedPrefetchData.playerResponse) {
            if (stripAdFields(obj.endpoint.watchEndpoint.unserializedPrefetchData.playerResponse, d + 1)) {
                stripped = true;
            }
        }
        return stripped;
    }

    function stripGlobalPlayerObjects() {
        safeCall(function () {
            if (window.ytInitialPlayerResponse) {
                stripAdFields(window.ytInitialPlayerResponse);
            }
            if (window.ytplayer) {
                if (window.ytplayer.bootstrapPlayerResponse) {
                    stripAdFields(window.ytplayer.bootstrapPlayerResponse);
                }
                if (window.ytplayer.config && window.ytplayer.config.args &&
                    window.ytplayer.config.args.raw_player_response &&
                    typeof window.ytplayer.config.args.raw_player_response === 'object') {
                    stripAdFields(window.ytplayer.config.args.raw_player_response);
                }
            }
            if (window.ytInitialData && window.ytInitialData.adSignalsInfo) {
                delete window.ytInitialData.adSignalsInfo;
            }
        });
    }

    function shouldInspectPlayerUrl(url) {
        if (!url || typeof url !== 'string') return false;
        if (url.indexOf('/ad_break') !== -1) return false;
        return url.indexOf('/youtubei/v1/player') !== -1 ||
            url.indexOf('/youtubei/v1/get_watch') !== -1 ||
            url.indexOf('/youtubei/v1/navigation/resolve_url') !== -1 ||
            url.indexOf('/youtubei/v1/reel/reel_item_watch') !== -1 ||
            url.indexOf('pbj=1') !== -1;
    }

    function shouldPatchNoAdOutboundUrl(url) {
        if (!url || typeof url !== 'string') return false;
        if (url.indexOf('/ad_break') !== -1) return false;
        return url.indexOf('/youtubei/v1/get_watch') !== -1 ||
            url.indexOf('/youtubei/v1/player') !== -1;
    }

    function extractPlayabilityStatus(data) {
        if (!data || typeof data !== 'object') return '';
        if (Array.isArray(data)) {
            for (var i = 0; i < data.length && i < 8; i++) {
                var s = extractPlayabilityStatus(data[i]);
                if (s) return s;
            }
            return '';
        }
        var ps = data.playabilityStatus ||
            (data.playerResponse && data.playerResponse.playabilityStatus) ||
            (data.response && data.response.playerResponse && data.response.playerResponse.playabilityStatus);
        return (ps && typeof ps.status === 'string') ? ps.status : '';
    }

    function patchNoAdRequestBody(url, rawBody, parseFn) {
        var result = { body: rawBody, patched: false, videoId: '', clientName: '', reason: 'unknown', prm: '' };
        if (!rawBody || typeof rawBody !== 'string') {
            result.reason = 'no_body';
            return result;
        }
        if (!state.config.masterEnabled || !state.config.deepJsonStrip) {
            result.reason = 'disabled';
            return result;
        }
        try {
            var payload = parseFn(rawBody);
            if (!payload || typeof payload !== 'object') {
                result.reason = 'not_obj';
                return result;
            }
            var clientName = payload.context && payload.context.client && payload.context.client.clientName;
            result.clientName = clientName === undefined || clientName === null ? '' : String(clientName);
            if (url.indexOf('/youtubei/v1/get_watch') !== -1) {
                var pr = payload.playerRequest;
                if (!isMwebClient(clientName)) {
                    result.reason = 'bad_c';
                    return result;
                }
                if (!pr || typeof pr !== 'object') {
                    result.reason = 'no_pr';
                    return result;
                }
                var vid = (typeof pr.videoId === 'string') ? pr.videoId : '';
                result.videoId = vid;
                if (typeof pr.params === 'string') {
                    result.prm = pr.params.slice(0, 8);
                }
                if (vid && noAdFallbackIds[vid]) {
                    result.reason = 'fallback';
                    return result;
                }
                if (typeof pr.params === 'string' && pr.params.indexOf('YAHIAQ') === 0) {
                    result.reason = 'yahiaq';
                    return result;
                }
                if (pr.params !== NO_AD_PARAMS) {
                    pr.params = NO_AD_PARAMS;
                    result.body = JSON.stringify(payload);
                    result.patched = true;
                    result.reason = 'ok';
                } else {
                    result.reason = 'already';
                }
            } else if (url.indexOf('/youtubei/v1/player') !== -1) {
                if (!isWebOrMwebClient(clientName)) {
                    result.reason = 'bad_c';
                    return result;
                }
                var pvid = (typeof payload.videoId === 'string') ? payload.videoId : '';
                result.videoId = pvid;
                if (typeof payload.params === 'string') {
                    result.prm = payload.params.slice(0, 8);
                }
                if (pvid && noAdFallbackIds[pvid]) {
                    result.reason = 'fallback';
                    return result;
                }
                if (typeof payload.params === 'string' && payload.params.indexOf('YAHIAQ') === 0) {
                    result.reason = 'yahiaq';
                    return result;
                }
                if (!payload.playbackContext || typeof payload.playbackContext !== 'object') {
                    payload.playbackContext = {};
                }
                if (!payload.playbackContext.contentPlaybackContext || typeof payload.playbackContext.contentPlaybackContext !== 'object') {
                    payload.playbackContext.contentPlaybackContext = {};
                }
                var cpc = payload.playbackContext.contentPlaybackContext;
                if (!cpc.isInlinePlaybackNoAd) {
                    cpc.isInlinePlaybackNoAd = true;
                    result.body = JSON.stringify(payload);
                    result.patched = true;
                    result.reason = 'ok';
                } else {
                    result.reason = 'already';
                }
            }
        } catch (_e) {
            result.reason = 'parse_err';
            result.err = String((_e && _e.message) || _e).slice(0, 28);
        }
        return result;
    }

    function textMightHaveAdKeys(rawText) {
        if (!rawText || typeof rawText !== 'string') return false;
        return rawText.indexOf('"adPlacements"') !== -1 ||
            rawText.indexOf('"playerAds"') !== -1 ||
            rawText.indexOf('"adSlots"') !== -1 ||
            rawText.indexOf('"adBreakUrl"') !== -1 ||
            rawText.indexOf('"muteOnStart"') !== -1;
    }

    function captureFormatsFromPlayerResponse(data) {
        safeCall(function () {
            if (!data || typeof data !== 'object') return;
            var vd = data.videoDetails;
            var videoId = (vd && vd.videoId) || '';
            if (videoId && vd) {
                var lenSec = parseInt(vd.lengthSeconds || '0', 10);
                if (!isFinite(lenSec) || lenSec < 0) lenSec = 0;
                state.capturedMetaByVideoId[videoId] = {
                    title: typeof vd.title === 'string' ? vd.title.trim() : '',
                    channel: typeof vd.author === 'string' ? vd.author.trim() : '',
                    lengthSeconds: lenSec
                };
                var metaKeys = Object.keys(state.capturedMetaByVideoId);
                if (metaKeys.length > 10) {
                    delete state.capturedMetaByVideoId[metaKeys[0]];
                }
            }
            var sd = data.streamingData;
            if (!videoId || !sd) return;
            var prog = Array.isArray(sd.formats) ? sd.formats : [];
            var adapt = Array.isArray(sd.adaptiveFormats) ? sd.adaptiveFormats : [];
            if (prog.length === 0 && adapt.length === 0) return;

            var extracted = [];
            var seen = {};
            function collect(arr, isAdaptive) {
                for (var i = 0; i < arr.length; i++) {
                    var f = arr[i];
                    if (!f || typeof f.url !== 'string') continue;
                    var u = f.url.trim();
                    if (!/^https?:\/\//i.test(u) || seen[u]) continue;
                    seen[u] = true;
                    var mime = f.mimeType || 'video/mp4';
                    var isAudio = mime.toLowerCase().indexOf('audio/') === 0;
                    var sizeNum = parseInt(f.contentLength || '0', 10);
                    if (!isFinite(sizeNum) || sizeNum < 0) sizeNum = 0;
                    var bitrate = parseInt(f.bitrate || '0', 10);
                    if (!isFinite(bitrate) || bitrate < 0) bitrate = 0;
                    var fps = parseInt(f.fps || '0', 10);
                    if (!isFinite(fps) || fps < 0) fps = 0;
                    var height = parseInt(f.height || '0', 10);
                    if (!isFinite(height) || height < 0) height = 0;
                    extracted.push({
                        url: u,
                        qualityLabel: f.qualityLabel || (isAudio && bitrate > 0 ? Math.round(bitrate / 1000) + 'kbps' : (f.quality || (isAudio ? 'Audio' : 'Video'))),
                        mimeType: mime,
                        contentLength: sizeNum,
                        itag: typeof f.itag === 'number' ? f.itag : 0,
                        isAudioOnly: isAudio,
                        isAdaptiveVideoOnly: isAdaptive && !isAudio,
                        bitrate: bitrate,
                        fps: fps,
                        height: height
                    });
                }
            }
            collect(prog, false);
            collect(adapt, true);
            if (extracted.length > 0) {
                state.capturedFormatsByVideoId[videoId] = extracted;
                var fmtKeys = Object.keys(state.capturedFormatsByVideoId);
                if (fmtKeys.length > 10) {
                    delete state.capturedFormatsByVideoId[fmtKeys[0]];
                }
            }
        });
    }

    window.__tubeShieldGetDownloadInfo = function () {
        var result = {
            videoId: '',
            title: getCleanVideoTitle(),
            pageUrl: window.location.href || '',
            formats: []
        };
        safeCall(function () {
            var vid = extractVideoId(window.location.href) || state.currentVideoId || '';
            result.videoId = vid;

            // Refresh from ytInitialPlayerResponse in case SPA or initial load populated it
            if (window.ytInitialPlayerResponse) {
                captureFormatsFromPlayerResponse(window.ytInitialPlayerResponse);
            }

            var list = (vid && state.capturedFormatsByVideoId[vid])
                ? state.capturedFormatsByVideoId[vid].slice()
                : [];

            // Also include direct non-blob <video>.currentSrc as a fallback for progressive embeds/videos
            var video = getMainVideo();
            var curSrc = (video && (video.currentSrc || video.src)) || '';
            if (curSrc && /^https?:\/\//i.test(curSrc) && curSrc.indexOf('blob:') !== 0) {
                var alreadyHas = list.some(function (item) { return item.url === curSrc; });
                if (!alreadyHas) {
                    var label = (video.videoHeight && video.videoHeight > 0) ? (video.videoHeight + 'p') : 'Current';
                    list.push({
                        url: curSrc,
                        qualityLabel: label,
                        mimeType: 'video/mp4',
                        contentLength: 0,
                        itag: 0
                    });
                }
            }

            result.formats = list;
        });
        return JSON.stringify(result);
    };

    window.__tubeShieldCaptureFormats = captureFormatsFromPlayerResponse;

    function installJsonStripper() {
        if (state.jsonHookInstalled || window.__tubeShieldJsonDocStartInstalled) return;
        state.jsonHookInstalled = true;

        var origJsonParse = JSON.parse;

        function processPlayerResponse(response, rawText) {
            if (!rawText) return { response: response, data: null, stripped: false };
            var shouldStrip = state.config.masterEnabled && state.config.deepJsonStrip;
            if (!shouldStrip || !textMightHaveAdKeys(rawText)) {
                setTimeout(function () {
                    safeCall(function () {
                        var lazyInfo = parseJsonWithXssi(rawText, origJsonParse);
                        captureFormatsFromPlayerResponse(lazyInfo.data);
                    });
                }, 250);
                return { response: response, data: null, stripped: false };
            }
            var parsedInfo = parseJsonWithXssi(rawText, origJsonParse);
            var data = parsedInfo.data;
            setTimeout(function () { captureFormatsFromPlayerResponse(data); }, 120);
            if (stripAdFields(data)) {
                var bodyStr = parsedInfo.prefix + JSON.stringify(data);
                var newHeaders = new Headers(response.headers);
                newHeaders.delete('content-length');
                newHeaders.delete('content-encoding');
                var rewritten = new Response(bodyStr, {
                    status: response.status,
                    statusText: response.statusText,
                    headers: newHeaders
                });
                if (response.url) {
                    try { Object.defineProperty(rewritten, 'url', { value: response.url }); } catch (_u) {}
                }
                return { response: rewritten, data: data, stripped: true };
            }
            return { response: response, data: data, stripped: false };
        }

        // Hook window.fetch
        if (typeof window.fetch === 'function') {
            var origFetch = window.fetch;
            window.fetch = function () {
                var self = this;
                var origArgs = Array.prototype.slice.call(arguments);
                var reqUrl = '';
                var reqBodyStr = '';
                var decodedBody = { str: '', bt: 'none' };
                var isReqObj = false;
                safeCall(function () {
                    isReqObj = (typeof Request !== 'undefined' && origArgs[0] instanceof Request);
                    reqUrl = extractUrlString(origArgs[0]);
                    if (origArgs[1] && origArgs[1].body !== undefined && origArgs[1].body !== null) {
                        decodedBody = decodeBodySync(origArgs[1].body);
                        reqBodyStr = decodedBody.str;
                    }
                });

                // Immediately bypass non-https requests (including YouTube's f.i_ data: URI Request bait)
                if (reqUrl && reqUrl.indexOf('https://') !== 0 && reqUrl.indexOf('http://') !== 0 && reqUrl.indexOf('/') !== 0) {
                    return origFetch.apply(self, origArgs);
                }

                var runFetchAndInspect = function (callArgs, patchedMeta, retryArgs) {
                    var promise = origFetch.apply(self, callArgs);
                    if (!shouldInspectPlayerUrl(reqUrl)) {
                        return promise;
                    }
                    return promise.then(function (response) {
                        try {
                            var cloned = response.clone();
                            var contentType = (cloned.headers.get('content-type') || '').toLowerCase();
                            if (contentType.indexOf('json') === -1 && contentType.indexOf('javascript') === -1) {
                                return response;
                            }
                            return cloned.text().then(function (rawText) {
                                if (!rawText) return response;
                                var hadAdKeys = textMightHaveAdKeys(rawText);
                                var status = '';
                                if (patchedMeta && patchedMeta.patched && retryArgs) {
                                    try {
                                        var checkInfo = parseJsonWithXssi(rawText, origJsonParse);
                                        status = extractPlayabilityStatus(checkInfo.data);
                                        if (status === 'ERROR' || status === 'UNPLAYABLE') {
                                            if (patchedMeta.videoId) {
                                                noAdFallbackIds[patchedMeta.videoId] = true;
                                            }
                                            recordNetLog({
                                                t: Date.now(),
                                                p: getNetPath(reqUrl),
                                                c: patchedMeta.clientName || '',
                                                pa: 1,
                                                st: status,
                                                ak: hadAdKeys ? 1 : 0,
                                                s: 0,
                                                r: 1,
                                                bt: patchedMeta.bt || '',
                                                why: 'fallback_err',
                                                prm: patchedMeta.prm || ''
                                            });
                                            return origFetch.apply(self, retryArgs).then(function (retryResp) {
                                                try {
                                                    var rc = retryResp.clone();
                                                    return rc.text().then(function (rTxt) {
                                                        return processPlayerResponse(retryResp, rTxt).response;
                                                    }).catch(function () { return retryResp; });
                                                } catch (_re) {
                                                    return retryResp;
                                                }
                                            });
                                        }
                                    } catch (_ce) {}
                                }
                                var processed = processPlayerResponse(response, rawText);
                                if (shouldPatchNoAdOutboundUrl(reqUrl)) {
                                    if (!status && processed.data) {
                                        status = extractPlayabilityStatus(processed.data);
                                    }
                                    var logEntry = {
                                        t: Date.now(),
                                        p: getNetPath(reqUrl),
                                        c: (patchedMeta && patchedMeta.clientName) ? patchedMeta.clientName : '',
                                        pa: (patchedMeta && patchedMeta.patched) ? 1 : 0,
                                        st: status || String(response.status || ''),
                                        ak: hadAdKeys ? 1 : 0,
                                        s: processed.stripped ? 1 : 0,
                                        r: 0,
                                        bt: (patchedMeta && patchedMeta.bt) ? patchedMeta.bt : decodedBody.bt,
                                        why: (patchedMeta && patchedMeta.reason) ? patchedMeta.reason : 'skip',
                                        prm: (patchedMeta && patchedMeta.prm) ? patchedMeta.prm : ''
                                    };
                                    if (patchedMeta) {
                                        if (patchedMeta.enc) logEntry.enc = patchedMeta.enc;
                                        if (patchedMeta.ct) logEntry.ct = patchedMeta.ct;
                                        if (patchedMeta.len) logEntry.len = patchedMeta.len;
                                        if (patchedMeta.hex) logEntry.hex = patchedMeta.hex;
                                        if (patchedMeta.err) logEntry.err = patchedMeta.err;
                                    }
                                    recordNetLog(logEntry);
                                }
                                return processed.response;
                            }).catch(function () {
                                return response;
                            });
                        } catch (_e) {
                            return response;
                        }
                    });
                };

                if (shouldPatchNoAdOutboundUrl(reqUrl)) {
                    if (reqBodyStr) {
                        var patchInfo = patchNoAdRequestBody(reqUrl, reqBodyStr, origJsonParse);
                        patchInfo.bt = decodedBody.bt;
                        if (patchInfo.patched) {
                            var patchedInit = Object.assign({}, origArgs[1], { body: patchInfo.body });
                            if (patchedInit.headers) patchedInit.headers = stripContentLength(patchedInit.headers, true);
                            var retryReqArgs = [origArgs[0], origArgs[1]];
                            return runFetchAndInspect([origArgs[0], patchedInit], patchInfo, retryReqArgs);
                        }
                        return runFetchAndInspect(origArgs, patchInfo, null);
                    } else if (decodedBody.bt === 'blob' && origArgs[1] && origArgs[1].body && typeof origArgs[1].body.arrayBuffer === 'function') {
                        var bEnc = '';
                        var bCt = '';
                        try {
                            if (origArgs[1].headers && typeof Headers !== 'undefined') {
                                var bh = origArgs[1].headers instanceof Headers ? origArgs[1].headers : new Headers(origArgs[1].headers);
                                bEnc = bh.get('content-encoding') || '';
                                bCt = (bh.get('content-type') || '').slice(0, 24);
                            }
                        } catch (_bh) {}
                        return origArgs[1].body.arrayBuffer().then(function (ab) {
                            return decodeBytesMaybeCompressed(ab, bEnc);
                        }).then(function (dec) {
                            if (!dec.ok) {
                                return runFetchAndInspect(origArgs, { clientName: '', patched: false, reason: 'dec_err', bt: 'blob', enc: dec.enc, ct: bCt, len: dec.len, hex: dec.hex, err: dec.err || '', prm: '' }, null);
                            }
                            var bPatch = patchNoAdRequestBody(reqUrl, dec.str, origJsonParse);
                            bPatch.bt = 'blob';
                            bPatch.enc = dec.enc;
                            if (bPatch.reason === 'parse_err') {
                                bPatch.ct = bCt; bPatch.len = dec.len; bPatch.hex = dec.hex;
                            }
                            if (bPatch.patched) {
                                var bInit = Object.assign({}, origArgs[1], { body: bPatch.body });
                                if (bInit.headers) bInit.headers = stripContentLength(bInit.headers, true);
                                return runFetchAndInspect([origArgs[0], bInit], bPatch, [origArgs[0], origArgs[1]]);
                            }
                            return runFetchAndInspect(origArgs, bPatch, null);
                        }).catch(function (be) {
                            return runFetchAndInspect(origArgs, { clientName: '', patched: false, reason: 'blob_err', bt: 'blob', ct: bCt, err: String(be && be.message || be).slice(0, 24), prm: '' }, null);
                        });
                    } else if (isReqObj && !(origArgs[1] && origArgs[1].body !== undefined && origArgs[1].body !== null)) {
                        var reqObj = origArgs[0];
                        var reqBt = origArgs[1] ? 'req+init' : 'req';
                        var rEnc = '';
                        var rCt = '';
                        try {
                            if (reqObj.headers && typeof reqObj.headers.get === 'function') {
                                rEnc = reqObj.headers.get('content-encoding') || '';
                                rCt = (reqObj.headers.get('content-type') || '').slice(0, 24);
                            }
                        } catch (_rh) {}
                        try {
                            if (reqObj.method === 'POST' && !reqObj.bodyUsed && typeof reqObj.clone === 'function') {
                                var reqRetryClone = reqObj.clone();
                                var readBufPromise = (typeof reqObj.clone().arrayBuffer === 'function')
                                    ? reqObj.clone().arrayBuffer()
                                    : reqObj.clone().text().then(function (t) { return new TextEncoder().encode(t).buffer; });
                                return readBufPromise.then(function (ab) {
                                    return decodeBytesMaybeCompressed(ab, rEnc);
                                }).then(function (dec) {
                                    if (!dec.ok) {
                                        return runFetchAndInspect(origArgs, { clientName: '', patched: false, reason: 'dec_err', bt: reqBt, enc: dec.enc, ct: rCt, len: dec.len, hex: dec.hex, err: dec.err || '', prm: '' }, null);
                                    }
                                    var trimmed = dec.str ? dec.str.trim() : '';
                                    if (!trimmed || (trimmed.charAt(0) !== '{' && trimmed.charAt(0) !== '[')) {
                                        return runFetchAndInspect(origArgs, { clientName: '', patched: false, reason: 'non_json', bt: reqBt, enc: dec.enc, ct: rCt, len: dec.len, hex: dec.hex, prm: '' }, null);
                                    }
                                    var reqPatch = patchNoAdRequestBody(reqUrl, trimmed, origJsonParse);
                                    reqPatch.bt = reqBt;
                                    reqPatch.enc = dec.enc;
                                    if (reqPatch.reason === 'parse_err') {
                                        reqPatch.ct = rCt; reqPatch.len = dec.len; reqPatch.hex = dec.hex;
                                    }
                                    if (reqPatch.patched) {
                                        var mergedHeaders = null;
                                        try {
                                            if (typeof Headers !== 'undefined') {
                                                mergedHeaders = new Headers((origArgs[1] && origArgs[1].headers) || reqObj.headers);
                                                mergedHeaders.delete('content-length');
                                                mergedHeaders.delete('content-encoding');
                                            }
                                        } catch (_mh) {}
                                        var reqInit = origArgs[1] ? Object.assign({}, origArgs[1], { body: reqPatch.body }) : { body: reqPatch.body };
                                        if (mergedHeaders) reqInit.headers = mergedHeaders;
                                        var patchedReq = new Request(reqObj, reqInit);
                                        var retryReq = origArgs[1] ? new Request(reqRetryClone, origArgs[1]) : reqRetryClone;
                                        return runFetchAndInspect([patchedReq], reqPatch, [retryReq]);
                                    }
                                    return runFetchAndInspect(origArgs, reqPatch, null);
                                }).catch(function (re) {
                                    return runFetchAndInspect(origArgs, { clientName: '', patched: false, reason: 'req_err', bt: reqBt, enc: rEnc, ct: rCt, err: String(re && re.message || re).slice(0, 24), prm: '' }, null);
                                });
                            } else {
                                return runFetchAndInspect(origArgs, { clientName: '', patched: false, reason: 'req_' + String(reqObj.method || '') + (reqObj.bodyUsed ? '_used' : ''), bt: reqBt, enc: rEnc, ct: rCt, prm: '' }, null);
                            }
                        } catch (_re) {}
                    } else {
                        return runFetchAndInspect(origArgs, { clientName: '', patched: false, reason: 'no_str_body', bt: decodedBody.bt, prm: '' }, null);
                    }
                }

                return runFetchAndInspect(origArgs, null, null);
            };
        }

        // Hook XMLHttpRequest for legacy player requests
        safeCall(function () {
            var origOpen = XMLHttpRequest.prototype.open;
            var origSend = XMLHttpRequest.prototype.send;
            var origResponseText = Object.getOwnPropertyDescriptor(XMLHttpRequest.prototype, 'responseText');
            var origResponse = Object.getOwnPropertyDescriptor(XMLHttpRequest.prototype, 'response');

            function stripXhrText(xhr, raw) {
                if (xhr.__tsRawLen === raw.length &&
                    xhr.__tsCachedUrl === xhr.__tsUrl &&
                    typeof xhr.__tsCachedText === 'string') {
                    return xhr.__tsCachedText;
                }
                var shouldStrip = state.config.masterEnabled && state.config.deepJsonStrip;
                if (!shouldStrip || !textMightHaveAdKeys(raw)) {
                    xhr.__tsRawLen = raw.length;
                    xhr.__tsCachedUrl = xhr.__tsUrl;
                    xhr.__tsCachedText = raw;
                    setTimeout(function () {
                        safeCall(function () {
                            var lazyInfo = parseJsonWithXssi(raw, origJsonParse);
                            captureFormatsFromPlayerResponse(lazyInfo.data);
                        });
                    }, 250);
                    return raw;
                }
                try {
                    var parsedInfo = parseJsonWithXssi(raw, origJsonParse);
                    var parsed = parsedInfo.data;
                    setTimeout(function () { captureFormatsFromPlayerResponse(parsed); }, 120);
                    var outText = raw;
                    if (stripAdFields(parsed)) {
                        outText = parsedInfo.prefix + JSON.stringify(parsed);
                    }
                    xhr.__tsRawLen = raw.length;
                    xhr.__tsCachedUrl = xhr.__tsUrl;
                    xhr.__tsCachedText = outText;
                    return outText;
                } catch (_e) {
                    return raw;
                }
            }

            XMLHttpRequest.prototype.open = function (method, url) {
                this.__tsUrl = extractUrlString(url);
                this.__tsRawLen = -1;
                this.__tsCachedUrl = '';
                this.__tsCachedText = null;
                return origOpen.apply(this, arguments);
            };

            XMLHttpRequest.prototype.send = function (body) {
                if (shouldPatchNoAdOutboundUrl(this.__tsUrl)) {
                    var dec = decodeBodySync(body);
                    var patchInfo = dec.str
                        ? patchNoAdRequestBody(this.__tsUrl, dec.str, origJsonParse)
                        : { body: body, patched: false, clientName: '', reason: 'no_str_body', prm: '' };
                    recordNetLog({
                        t: Date.now(),
                        p: getNetPath(this.__tsUrl),
                        c: patchInfo.clientName || '',
                        pa: patchInfo.patched ? 1 : 0,
                        st: 'xhr',
                        ak: 0,
                        s: 0,
                        r: 0,
                        bt: 'xhr_' + dec.bt,
                        why: patchInfo.reason || 'skip',
                        prm: patchInfo.prm || ''
                    });
                    if (patchInfo.patched) {
                        return origSend.call(this, patchInfo.body);
                    }
                }
                return origSend.apply(this, arguments);
            };

            if (origResponseText && origResponseText.get) {
                Object.defineProperty(XMLHttpRequest.prototype, 'responseText', {
                    configurable: true,
                    get: function () {
                        var raw = origResponseText.get.call(this);
                        if (this.readyState === 4 &&
                            shouldInspectPlayerUrl(this.__tsUrl) &&
                            typeof raw === 'string' &&
                            raw.length > 0) {
                            return stripXhrText(this, raw);
                        }
                        return raw;
                    }
                });
            }

            if (origResponse && origResponse.get) {
                Object.defineProperty(XMLHttpRequest.prototype, 'response', {
                    configurable: true,
                    get: function () {
                        var raw = origResponse.get.call(this);
                        if (this.readyState === 4 && shouldInspectPlayerUrl(this.__tsUrl)) {
                            if (raw && typeof raw === 'object') {
                                captureFormatsFromPlayerResponse(raw);
                                if (state.config.masterEnabled && state.config.deepJsonStrip) {
                                    stripAdFields(raw);
                                }
                            } else if (typeof raw === 'string' && raw.length > 0) {
                                return stripXhrText(this, raw);
                            }
                        }
                        return raw;
                    }
                });
            }
        });
    }

    // ---- Video Ad Auto-Skip ----
    var SKIP_BUTTON_SELECTORS = [
        '.ytp-skip-ad-button',
        '.ytp-ad-skip-button',
        '.ytp-ad-skip-button-modern',
        '.ytp-ad-skip-button-container button',
        '.ytp-ad-skip-button-slot button',
        'button.ytp-ad-skip-button-modern',
        '.ytp-skip-ad-button__text',
        '.videoAdUiSkipButton',
        'ytm-ad-skip-button-renderer button',
        'button[class*="skip-ad" i]',
        'button[aria-label*="skip ad" i]',
        'button[aria-label*="skip" i][class*="ad" i]',
        'button[aria-label*="विज्ञापन छोड़ें"]',
        'button[aria-label*="स्किप"]'
    ];

    var CLOSE_OVERLAY_SELECTORS = [
        '.ytp-ad-overlay-close-button',
        '.ytp-ad-overlay-close-container button',
        'ytm-mealbar-promo-renderer button[aria-label="No thanks"]',
        'ytm-mealbar-promo-renderer button[aria-label="Dismiss"]',
        'ytm-upsell-dialog-renderer button[aria-label="Close"]'
    ];

    function isScrollingRecently() {
        return state.lastScrollMs > 0 && (Date.now() - state.lastScrollMs) < 380;
    }

    function getMainVideo() {
        var cached = state.cachedVideo;
        if (cached && cached.isConnected && !cached.paused && !cached.ended) {
            return cached;
        }
        var all = document.querySelectorAll('video');
        for (var i = 0; i < all.length; i++) {
            var candidate = all[i];
            if (candidate && candidate.isConnected && !candidate.paused && !candidate.ended && candidate.readyState >= 1) {
                state.cachedVideo = candidate;
                return candidate;
            }
        }
        if (cached && cached.isConnected) {
            return cached;
        }
        var v = document.querySelector('video.html5-main-video') || (all.length > 0 ? all[0] : null);
        state.cachedVideo = v || null;
        return state.cachedVideo;
    }

    function getPlayerElement() {
        var cached = state.cachedPlayer;
        if (cached && cached.isConnected) {
            if (!isShortsUrl(window.location.href) || cached.id === 'shorts-player') {
                return cached;
            }
        }
        var scopedPlayer = document.querySelector('ytm-app .html5-video-player, ytd-app .html5-video-player, #player-container-id .html5-video-player');
        var p = isShortsUrl(window.location.href)
            ? (document.getElementById('shorts-player') || document.getElementById('movie_player') || scopedPlayer)
            : (document.getElementById('movie_player') || scopedPlayer);
        state.cachedPlayer = p || null;
        return state.cachedPlayer;
    }

    function isAdClassActive() {
        var player = getPlayerElement();
        return !!(player && (player.classList.contains('ad-showing') || player.classList.contains('ad-interrupting')));
    }

    function hasVisibleAdOverlay() {
        var player = getPlayerElement();
        var overlay = (player && player.querySelector('.ytp-ad-player-overlay, .ytp-ad-player-overlay-layout, .ytp-ad-preview-container, .ytp-ad-simple-ad-badge')) ||
            document.querySelector('ytm-app ytm-player-ad-overlay');
        if (!overlay || !overlay.isConnected) return false;
        var style = window.getComputedStyle(overlay);
        return !!(style && style.display !== 'none' && style.visibility !== 'hidden' && style.opacity !== '0');
    }

    function clickMatchingButton(selectors, scopeEl) {
        var root = scopeEl && typeof scopeEl.querySelector === 'function' ? scopeEl : document;
        for (var i = 0; i < selectors.length; i++) {
            var el = root.querySelector(selectors[i]);
            if (!el) continue;
            var btn = (el.tagName && el.tagName.toLowerCase() !== 'button' && el.closest)
                ? (el.closest('button') || el)
                : el;
            if (btn && typeof btn.click === 'function' && !btn.disabled) {
                var style = window.getComputedStyle(btn);
                if (style && style.display !== 'none' && style.visibility !== 'hidden' && style.opacity !== '0') {
                    var rect = typeof btn.getBoundingClientRect === 'function' ? btn.getBoundingClientRect() : null;
                    if (!rect || (rect.width > 0 && rect.height > 0)) {
                        btn.click();
                        return true;
                    }
                }
            }
        }
        return false;
    }

    function ensureFastAdTimer() {
        if (state.adSkipTimerId) return;
        state.adSkipTimerId = setInterval(function () {
            if (!state.adActive || !state.config.masterEnabled || !state.config.autoSkipAds) {
                stopFastAdTimer();
                return;
            }
            handleVideoAds();
        }, 250);
    }

    function stopFastAdTimer() {
        if (state.adSkipTimerId) {
            clearInterval(state.adSkipTimerId);
            state.adSkipTimerId = null;
        }
    }

    function callPlayerSkipAd(player, nowMs) {
        if (!player) return;
        if (typeof player.skipAd !== 'function' && typeof player.finishAd !== 'function') return;
        var attempts = state.adSkipAttempts || 0;
        if (attempts >= 3) return;
        if ((nowMs - (state.lastSkipAdCallMs || 0)) < 450) return;
        state.lastSkipAdCallMs = nowMs;
        state.adSkipAttempts = attempts + 1;
        if (typeof player.skipAd === 'function') {
            try { player.skipAd(); } catch (_e) {}
        }
        if (typeof player.finishAd === 'function') {
            try { player.finishAd(); } catch (_e2) {}
        }
    }

    function getStartSecondsFromUrl() {
        try {
            var u = new URL(window.location.href);
            var t = u.searchParams.get('t') || u.searchParams.get('start') || '';
            var sec = parseInt(t, 10);
            return (isFinite(sec) && sec > 0) ? sec : 0;
        } catch (_e) {
            return 0;
        }
    }

    function handleVideoAds(includeOverlayCheck) {
        if (isNativeAudioOnlyActive()) {
            stopFastAdTimer();
            silenceAllWebVideos();
            return;
        }
        if (!state.config.masterEnabled || !state.config.autoSkipAds) {
            state.adActive = false;
            stopFastAdTimer();
            restoreVideoStateIfNeeded();
            return;
        }

        safeCall(function () {
            var doOverlaySweep = !!includeOverlayCheck;
            if (doOverlaySweep && !isScrollingRecently() && (state.adActive || state.currentVideoId)) {
                clickMatchingButton(CLOSE_OVERLAY_SELECTORS);
            }

            var video = getMainVideo();
            var activeP = getPlayerElement();
            var adClassNow = isAdClassActive();

            if (adClassNow) {
                var hasDuration = !!(video && isFinite(video.duration) && video.duration > 0.5);
                var isRealLongVideo = hasDuration && video.duration > 180;
                if (isRealLongVideo) {
                    // Never treat a full-length (>3 min) video as an ad if ad-showing class flickers.
                    state.adActive = false;
                    state.adSkipAttempts = 0;
                    stopFastAdTimer();
                    restoreVideoStateIfNeeded();
                    return;
                }

                var nowAd = Date.now();
                if (!state.adActive) {
                    state.adActive = true;
                    state.adStartMs = nowAd;
                    state.adEstimatedDuration = 0;
                    state.adStuckKickCount = 0;
                    state.lastStuckAdKickMs = 0;
                    state.lastSkipAdCallMs = 0;
                    state.adSkipAttempts = 0;
                    if (video) {
                        if (state.savedMuted === null) {
                            state.savedMuted = video.muted;
                        }
                        if (state.savedRate === null) {
                            var curRate = (isFinite(video.playbackRate) && video.playbackRate > 0) ? video.playbackRate : 1;
                            state.savedRate = curRate;
                        }
                    }
                }
                ensureFastAdTimer();

                // 1. Gently invoke player skip/finish hooks (throttled >= 450ms, max 3 per ad).
                //    Avoid synthetic skip-button clicks (untrusted click events trigger player abnormality handlers).
                callPlayerSkipAd(activeP, nowAd);

                // 2. Mute immediately and keep speed within <= 2.0x only when ad media is buffered and <= 180s.
                //    Avoid fake 'ended' dispatches, loadVideoById resets, currentTime seeks, and extreme playbackRate values.
                if (video) {
                    var hasMediaError = !!video.error;
                    var hasBuffered = !!(video.buffered && video.buffered.length > 0);

                    if (hasDuration && video.duration <= 180) {
                        state.adEstimatedDuration = Math.max(state.adEstimatedDuration, video.duration);
                    }
                    if (!video.muted) {
                        video.muted = true;
                    }
                    if (hasDuration && video.duration <= 180 && !hasMediaError && video.readyState >= 2 && hasBuffered) {
                        if (video.playbackRate !== 2) {
                            try {
                                video.playbackRate = 2;
                            } catch (_e1) {}
                        }
                    }
                }
            } else if (state.adActive) {
                // Ad just finished — stop fast timer, restore audio/speed, and immediately play real video
                stopFastAdTimer();
                var elapsedSec = Math.max(0, (Date.now() - state.adStartMs) / 1000);
                var savedSec = state.adEstimatedDuration > 0
                    ? Math.max(0, state.adEstimatedDuration - elapsedSec)
                    : 15.0; // reasonable default when duration was hidden
                savedSec = Math.min(savedSec, 120.0);

                state.adActive = false;
                state.adStuckKickCount = 0;
                state.adSkipAttempts = 0;
                state.autoKickVideoId = '';
                restoreVideoStateIfNeeded();

                if (!isNativeAudioOnlyActive() &&
                    !state.appBackgrounded &&
                    !state.userPaused &&
                    video &&
                    (video.currentSrc || video.src) &&
                    video.paused &&
                    !video.ended) {
                    var rp = video.play();
                    if (rp && typeof rp.catch === 'function') rp.catch(function () {});
                }

                if (bridge && bridge.onVideoAdSkipped) {
                    bridge.onVideoAdSkipped(savedSec, 'Video ad skipped');
                }
            }
        });
    }

    function restoreVideoStateIfNeeded() {
        var video = getMainVideo();
        if (!video) return;
        if (state.savedMuted !== null) {
            video.muted = state.savedMuted;
            state.savedMuted = null;
        }
        if (state.savedRate !== null) {
            var rateToRestore = (isFinite(state.savedRate) && state.savedRate >= 0.25 && state.savedRate <= 2.5)
                ? state.savedRate
                : 1;
            try {
                video.playbackRate = rateToRestore;
            } catch (_e) {}
            state.savedRate = null;
        }
    }

    // ---- SponsorBlock Auto-Skip & Undo Toast ----
    function formatSec(sec) {
        var s = Math.max(0, Math.round(sec));
        var m = Math.floor(s / 60);
        var r = s % 60;
        return m > 0 ? (m + ':' + (r < 10 ? '0' : '') + r) : (r + 's');
    }

    function prettifyCategory(cat) {
        if (!cat) return 'Sponsor';
        if (cat === 'selfpromo') return 'Self-Promo';
        return cat.charAt(0).toUpperCase() + cat.slice(1);
    }

    function showSkipToast(category, durationSec, undoStartTime, segmentUuid) {
        safeCall(function () {
            var old = document.getElementById('tubeshield-toast');
            if (old && old.parentNode) old.parentNode.removeChild(old);
            if (state.toastTimerId) {
                clearTimeout(state.toastTimerId);
                state.toastTimerId = null;
            }

            var toast = document.createElement('div');
            toast.id = 'tubeshield-toast';
            toast.style.cssText = [
                'position:fixed',
                'left:14px',
                'bottom:76px',
                'z-index:2147483646',
                'display:flex',
                'align-items:center',
                'gap:10px',
                'padding:9px 14px',
                'border-radius:999px',
                'background:rgba(16,24,20,0.94)',
                'border:1px solid rgba(16,185,129,0.55)',
                'color:#F4F4F5',
                'font-family:-apple-system,BlinkMacSystemFont,Roboto,sans-serif',
                'font-size:13px',
                'font-weight:500',
                'box-shadow:0 6px 20px rgba(0,0,0,0.45)',
                'backdrop-filter:blur(8px)',
                '-webkit-backdrop-filter:blur(8px)',
                'transition:opacity 0.2s ease'
            ].join(';');

            var dot = document.createElement('span');
            dot.style.cssText = 'width:8px;height:8px;border-radius:50%;background:#10B981;flex-shrink:0;';

            var text = document.createElement('span');
            text.textContent = 'Skipped ' + prettifyCategory(category) + ' · ' + formatSec(durationSec);

            var undoBtn = document.createElement('button');
            undoBtn.textContent = 'Undo';
            undoBtn.style.cssText = [
                'background:rgba(255,255,255,0.14)',
                'color:#10B981',
                'border:none',
                'border-radius:999px',
                'padding:4px 10px',
                'font-size:12px',
                'font-weight:600',
                'cursor:pointer'
            ].join(';');
            undoBtn.onclick = function (ev) {
                ev.stopPropagation();
                state.skippedSegmentCooldown[segmentUuid] = Date.now() + 30000;
                var video = getMainVideo();
                if (video) {
                    video.currentTime = Math.max(0, undoStartTime);
                }
                if (toast.parentNode) toast.parentNode.removeChild(toast);
            };

            toast.appendChild(dot);
            toast.appendChild(text);
            toast.appendChild(undoBtn);
            document.body.appendChild(toast);

            state.toastTimerId = setTimeout(function () {
                if (toast.parentNode) {
                    toast.style.opacity = '0';
                    setTimeout(function () {
                        if (toast.parentNode) toast.parentNode.removeChild(toast);
                    }, 220);
                }
            }, 4200);
        });
    }

    function handleSponsorSegments() {
        if (!state.config.masterEnabled || !state.config.sponsorBlockEnabled) return;
        if (state.adActive) return;
        var segs = state.segments;
        if (!segs || segs.length === 0) return;

        var video = getMainVideo();
        if (!video || video.paused || !isFinite(video.currentTime)) return;

        var t = video.currentTime;
        var now = Date.now();

        for (var i = 0; i < segs.length; i++) {
            var seg = segs[i];
            if (t >= seg.start && t < seg.end - 0.35) {
                var cooldownUntil = state.skippedSegmentCooldown[seg.uuid] || 0;
                if (now < cooldownUntil) continue;

                state.skippedSegmentCooldown[seg.uuid] = now + 2000;
                var skippedDuration = Math.max(0, seg.end - t);
                try {
                    video.currentTime = seg.end;
                } catch (_e) {
                    continue;
                }
                showSkipToast(seg.category, skippedDuration, seg.start, seg.uuid);
                if (bridge && bridge.onSponsorSkipped) {
                    bridge.onSponsorSkipped(seg.category, skippedDuration);
                }
                break;
            }
        }
    }

    // ---- Video ID & Playback State Tracking ----
    function extractVideoId(urlStr) {
        try {
            var u = new URL(urlStr || window.location.href);
            var v = u.searchParams.get('v');
            if (v && /^[A-Za-z0-9_-]{11}$/.test(v)) return v;
            var match = u.pathname.match(/\/(?:shorts|live|embed)\/([A-Za-z0-9_-]{11})/);
            if (match && match[1]) return match[1];
        } catch (_e) {}
        return '';
    }

    function checkVideoId(forceNotify) {
        var vid = extractVideoId(window.location.href);
        if (forceNotify || vid !== state.currentVideoId) {
            var changed = vid !== state.currentVideoId;
            state.currentVideoId = vid;
            if (changed) {
                stopFastAdTimer();
                if (state.adActive || state.savedMuted !== null || state.savedRate !== null) {
                    state.adActive = false;
                    restoreVideoStateIfNeeded();
                }
                state.adStuckKickCount = 0;
                state.lastStuckAdKickMs = 0;
                state.lastSkipAdCallMs = 0;
                if (vid !== state.adReloadedVideoId) {
                    state.adReloadedVideoId = '';
                }
                state.segments = [];
                state.skippedSegmentCooldown = {};
                state.lastAppliedVideoId = '';
                state.lastAppliedShortsVideoId = '';
                state.cachedVideo = null;
                state.cachedPlayer = null;
                state.autoKickVideoId = '';
                state.userPaused = false;
            }
            if (bridge && bridge.onVideoIdChanged && (changed || (forceNotify && vid))) {
                bridge.onVideoIdChanged(vid);
            }
        }
        maybeAutoApplyShortsQuality();
    }

    function getCleanVideoTitle() {
        var raw = (document.title || '').replace(/\s*-\s*YouTube\s*$/i, '').trim();
        return raw || 'YouTube';
    }

    function firstNonEmptyText(selectors) {
        for (var i = 0; i < selectors.length; i++) {
            var el = document.querySelector(selectors[i]);
            if (el && el.textContent) {
                var txt = el.textContent.replace(/\s+/g, ' ').trim();
                if (txt) return txt;
            }
        }
        return '';
    }

    function extractBestVideoMeta(videoId, isShort) {
        var title = '';
        var channel = '';
        var lengthSeconds = 0;

        // 1. Exact API-captured metadata matching this videoId (avoids stale DOM titles on SPA switches)
        var captured = videoId ? state.capturedMetaByVideoId[videoId] : null;
        if (captured) {
            if (captured.title) title = captured.title;
            if (captured.channel) channel = captured.channel;
            if (captured.lengthSeconds > 0) lengthSeconds = captured.lengthSeconds;
        }

        // 2. ytInitialPlayerResponse (only if videoId matches!)
        safeCall(function () {
            var pr = window.ytInitialPlayerResponse;
            if (pr && pr.videoDetails && pr.videoDetails.videoId === videoId) {
                if (!title && pr.videoDetails.title) title = String(pr.videoDetails.title).trim();
                if (!channel && pr.videoDetails.author) channel = String(pr.videoDetails.author).trim();
                if (!lengthSeconds) {
                    var l = parseInt(pr.videoDetails.lengthSeconds || '0', 10);
                    if (isFinite(l) && l > 0) lengthSeconds = l;
                }
            }
        });

        // 3. DOM fallbacks for mobile YouTube Watch / Shorts
        if (!title) {
            if (isShort) {
                title = firstNonEmptyText([
                    'ytm-shorts-player-controls .ytm-reel-player-header-title',
                    'h2.ytm-reel-player-header-title',
                    '.reel-player-header-renderer h2',
                    'reel-player-header-renderer h2'
                ]);
            } else {
                title = firstNonEmptyText([
                    'h2.slim-video-information-title .yt-core-attributed-string',
                    'h2.slim-video-information-title',
                    'ytm-slim-video-metadata-section-renderer h2',
                    'h1.ytd-watch-metadata yt-formatted-string',
                    'ytd-video-primary-info-renderer h1'
                ]);
            }
        }
        if (!title) {
            var docTitle = getCleanVideoTitle();
            if (docTitle && docTitle.toLowerCase() !== 'youtube') {
                title = docTitle;
            }
        }

        if (!channel) {
            if (isShort) {
                channel = firstNonEmptyText([
                    '.reel-player-header-renderer .reel-player-header-channel-title',
                    'ytm-reel-channel-bar-view-model .ytm-reel-channel-bar-channel-name',
                    '.ytm-reel-channel-bar-channel-name'
                ]);
            } else {
                channel = firstNonEmptyText([
                    '.slim-owner-channel-name .yt-core-attributed-string',
                    '.slim-owner-channel-name',
                    'ytm-slim-owner-renderer .slim-owner-channel-name',
                    '#owner #channel-name a'
                ]);
            }
        }

        return {
            title: title,
            channel: channel,
            lengthSeconds: lengthSeconds
        };
    }

    function reportWatchHistory(force) {
        if (!bridge || !bridge.onWatchHistoryUpdate) return;
        if (state.adActive) return;

        safeCall(function () {
            var vid = state.currentVideoId || extractVideoId(window.location.href);
            if (!vid || !/^[A-Za-z0-9_-]{11}$/.test(vid)) return;

            var video = getMainVideo();
            var isPlayingNow = !!(video && !video.paused && !video.ended && video.readyState >= 1);
            var isShort = (vid === state.currentVideoId && state.lastShortsState !== null)
                ? !!state.lastShortsState
                : isShortsUrl(window.location.href);
            var posSec = (video && isFinite(video.currentTime) && video.currentTime > 0)
                ? Math.floor(video.currentTime)
                : 0;
            var meta = extractBestVideoMeta(vid, isShort);
            var durSec = (video && isFinite(video.duration) && video.duration > 0)
                ? Math.floor(video.duration)
                : meta.lengthSeconds;

            var now = Date.now();
            var vidChanged = vid !== state.lastHistoryVideoId;
            var titleImproved = meta.title && meta.title !== state.lastHistoryTitle;
            var channelImproved = meta.channel && !state.lastHistoryChannel;
            var elapsed = now - (state.lastHistoryReportMs || 0);

            // Save on new video (once opened or playing), title/channel resolution, forced pause/end/nav,
            // or every ~10 seconds during playback to update resume position.
            var shouldSend = force ||
                vidChanged ||
                titleImproved ||
                channelImproved ||
                (isPlayingNow && elapsed >= 10000);

            if (!shouldSend) return;

            state.lastHistoryVideoId = vid;
            if (meta.title) state.lastHistoryTitle = meta.title;
            if (meta.channel) state.lastHistoryChannel = meta.channel;
            if (vidChanged && !meta.title) state.lastHistoryTitle = '';
            if (vidChanged && !meta.channel) state.lastHistoryChannel = '';
            state.lastHistoryReportMs = now;

            bridge.onWatchHistoryUpdate(
                vid,
                meta.title || '',
                meta.channel || '',
                !!isShort,
                posSec,
                durSec
            );
        });
    }

    window.__tubeShieldFlushHistory = function () {
        reportWatchHistory(true);
    };

    function attachVideoListeners(video) {
        if (!video || video.__tsListenersAttached) return;
        video.__tsListenersAttached = true;

        var onPlay = function () {
            state.userPaused = false;
            if (state.config.masterEnabled && state.config.autoSkipAds && (state.adActive || isAdClassActive())) {
                handleVideoAds();
            }
            checkPlaybackState();
            reportWatchHistory(true);
        };

        var onPause = function () {
            if (state.config.backgroundAudio &&
                state.appBackgrounded &&
                state.wasPlayingAtBackground &&
                !state.userPaused &&
                !video.ended &&
                state.resumeAttempts < 3 &&
                (Date.now() - state.appBackgroundedAtMs) < 5000) {
                state.resumeAttempts++;
                setTimeout(function () {
                    if (state.config.backgroundAudio &&
                        state.appBackgrounded &&
                        !state.userPaused &&
                        video.paused &&
                        !video.ended) {
                        var p = video.play();
                        if (p && typeof p.catch === 'function') p.catch(function () {});
                    }
                }, 180);
                return;
            }
            checkPlaybackState();
            reportWatchHistory(true);
        };

        var onEnded = function () {
            state.wasPlayingAtBackground = false;
            checkPlaybackState();
            reportWatchHistory(true);
        };

        var onAdReady = function () {
            if (state.config.masterEnabled && state.config.autoSkipAds && (state.adActive || isAdClassActive())) {
                handleVideoAds();
            }
        };

        var onStreamSwap = function () {
            state.autoKickVideoId = '';
        };

        video.addEventListener('play', onPlay);
        video.addEventListener('playing', onPlay);
        video.addEventListener('pause', onPause);
        video.addEventListener('ended', onEnded);
        video.addEventListener('emptied', onStreamSwap);
        video.addEventListener('loadstart', onStreamSwap);
        video.addEventListener('durationchange', onAdReady);
        video.addEventListener('canplay', function () {
            onAdReady();
            checkPlaybackState();
        });
        video.addEventListener('loadedmetadata', function () {
            onAdReady();
            checkPlaybackState();
            reportWatchHistory(false);
        });
    }

    function checkPlaybackState() {
        var video = getMainVideo();
        attachVideoListeners(video);
        applyPlaybackPrefsToVideo();
        if (!isNativeAudioOnlyActive() &&
            !state.appBackgrounded &&
            !state.userPaused &&
            state.currentVideoId &&
            video &&
            (video.currentSrc || video.src) &&
            video.paused &&
            !video.ended &&
            video.readyState >= 2 &&
            video.currentTime < 0.1 &&
            state.autoKickVideoId !== state.currentVideoId) {
            state.autoKickVideoId = state.currentVideoId;
            safeCall(function () {
                var kp = video.play();
                if (kp && typeof kp.catch === 'function') kp.catch(function () {});
            });
        }
        var playing = !!(video && !video.paused && !video.ended && video.readyState >= 1);
        var title = getCleanVideoTitle();
        if (playing) {
            state.userPaused = false;
            reportWatchHistory(false);
        }
        if (playing !== state.lastPlayingState || (playing && title !== state.lastTitleSent)) {
            state.lastPlayingState = playing;
            state.lastTitleSent = title;
            if (bridge && bridge.onPlaybackStateChanged) {
                bridge.onPlaybackStateChanged(playing, title);
            }
        }
    }

    // ---- Browse Feed Scroll Position Memory (Anchor-Card Tuned, Zero-Jump) ----
    var SCROLL_MEMORY_KEY = '__tsScrollMemory';
    var SCROLL_MEMORY_MAX_ENTRIES = 25;
    var SCROLL_MEMORY_MAX_AGE_MS = 6 * 60 * 60 * 1000;
    var SCROLL_RESTORE_MIN_Y = 80;
    var SCROLL_RESTORE_DELAYS = [0, 60, 140, 260, 420, 650, 950, 1300];
    var VIDEO_CARD_CONTAINER_SELECTOR = 'ytm-video-with-context-renderer, ytm-compact-video-renderer, ytm-rich-item-renderer, ytm-media-item';

    function isWatchOrShortsUrl(urlStr) {
        try {
            var u = new URL(urlStr || window.location.href, window.location.href);
            return /\/watch\b/.test(u.pathname) ||
                /\/shorts(?:\/|$|\?)/.test(u.pathname) ||
                /\/live\//.test(u.pathname) ||
                /\/embed\//.test(u.pathname);
        } catch (_e) {
            return false;
        }
    }

    function getBrowseScrollKey(urlStr) {
        try {
            var u = new URL(urlStr || window.location.href, window.location.href);
            if (!/(^|\.)youtube\.com$/i.test(u.hostname)) return null;
            if (isWatchOrShortsUrl(u.href)) return null;
            var path = u.pathname || '/';
            if (path.length > 1 && path.charAt(path.length - 1) === '/') {
                path = path.slice(0, -1);
            }
            var kept = [];
            var sq = u.searchParams.get('search_query');
            if (sq) kept.push('search_query=' + encodeURIComponent(sq));
            var list = u.searchParams.get('list');
            if (list) kept.push('list=' + encodeURIComponent(list));
            return kept.length > 0 ? (path + '?' + kept.join('&')) : path;
        } catch (_e) {
            return null;
        }
    }

    function readCurrentScrollY() {
        var docEl = document.documentElement;
        var se = document.scrollingElement || docEl;
        var y = window.scrollY;
        if (!isFinite(y) || y === 0) {
            if (se && se.scrollTop) y = se.scrollTop;
            else if (docEl && docEl.scrollTop) y = docEl.scrollTop;
            else if (document.body && document.body.scrollTop) y = document.body.scrollTop;
            else y = 0;
        }
        return (isFinite(y) && y > 0) ? y : 0;
    }

    function getMaxScrollY() {
        var docEl = document.documentElement;
        var body = document.body;
        var docH = docEl ? docEl.scrollHeight : 0;
        var bodyH = body ? body.scrollHeight : 0;
        var totalH = Math.max(docH, bodyH);
        var viewH = window.innerHeight || (docEl ? docEl.clientHeight : 0) || 0;
        return Math.max(0, totalH - viewH);
    }

    function captureAnchorFromElement(el) {
        if (!el || typeof el.closest !== 'function') return null;
        var link = el.matches && el.matches('a[href*="/watch"], a[href*="/shorts/"], a[href*="/live/"]')
            ? el
            : el.closest('a[href*="/watch"], a[href*="/shorts/"], a[href*="/live/"]');
        var card = el.closest(VIDEO_CARD_CONTAINER_SELECTOR) || link;
        if (!link && card && typeof card.querySelector === 'function') {
            link = card.querySelector('a[href*="/watch"], a[href*="/shorts/"], a[href*="/live/"]');
        }
        if (!link) return null;
        var href = '';
        try {
            href = link.getAttribute('href') || link.href || '';
        } catch (_e) {
            return null;
        }
        if (!href) return null;
        var absUrl = '';
        try {
            absUrl = new URL(href, window.location.href).href;
        } catch (_e) {
            return null;
        }
        var vid = extractVideoId(absUrl);
        if (!vid || !/^[A-Za-z0-9_-]{11}$/.test(vid)) return null;
        var rectEl = card || link;
        if (!rectEl || typeof rectEl.getBoundingClientRect !== 'function') return null;
        var rect = rectEl.getBoundingClientRect();
        if (!rect || !isFinite(rect.top)) return null;
        return { videoId: vid, offsetTop: Math.round(rect.top) };
    }

    function findAnchorTargetY(anchor) {
        if (!anchor || !anchor.videoId || !/^[A-Za-z0-9_-]{11}$/.test(anchor.videoId)) return null;
        var link = null;
        try {
            link = document.querySelector(
                'a[href*="v=' + anchor.videoId + '"], ' +
                'a[href*="/shorts/' + anchor.videoId + '"], ' +
                'a[href*="/live/' + anchor.videoId + '"]'
            );
        } catch (_e) {
            return null;
        }
        if (!link) return null;
        var card = (typeof link.closest === 'function' ? link.closest(VIDEO_CARD_CONTAINER_SELECTOR) : null) || link;
        if (!card || typeof card.getBoundingClientRect !== 'function') return null;
        var rect = card.getBoundingClientRect();
        if (!rect || !isFinite(rect.top) || (rect.width === 0 && rect.height === 0)) return null;
        var offsetTop = isFinite(anchor.offsetTop) ? anchor.offsetTop : 120;
        return Math.max(0, Math.round(readCurrentScrollY() + rect.top - offsetTop));
    }

    function loadScrollMemory() {
        if (state.scrollMemoryLoaded) return;
        state.scrollMemoryLoaded = true;
        safeCall(function () {
            if (typeof sessionStorage === 'undefined') return;
            var raw = sessionStorage.getItem(SCROLL_MEMORY_KEY);
            if (!raw) return;
            var parsed = JSON.parse(raw);
            if (!parsed || typeof parsed !== 'object') return;
            var now = Date.now();
            var cleaned = {};
            var keys = Object.keys(parsed);
            for (var i = 0; i < keys.length; i++) {
                var k = keys[i];
                var item = parsed[k];
                if (item && typeof item === 'object' && isFinite(item.y) && item.y >= 0) {
                    var ts = isFinite(item.ts) ? item.ts : 0;
                    if (ts > 0 && (now - ts) <= SCROLL_MEMORY_MAX_AGE_MS) {
                        var rec = { y: Math.round(item.y), ts: ts };
                        if (item.anchor && typeof item.anchor.videoId === 'string' &&
                            /^[A-Za-z0-9_-]{11}$/.test(item.anchor.videoId)) {
                            rec.anchor = {
                                videoId: item.anchor.videoId,
                                offsetTop: isFinite(item.anchor.offsetTop) ? Math.round(item.anchor.offsetTop) : 120
                            };
                        }
                        cleaned[k] = rec;
                    }
                }
            }
            state.savedScrollByKey = Object.assign({}, cleaned, state.savedScrollByKey || {});
        });
    }

    function persistScrollMemory() {
        safeCall(function () {
            var map = state.savedScrollByKey || {};
            var keys = Object.keys(map);
            if (keys.length > SCROLL_MEMORY_MAX_ENTRIES) {
                keys.sort(function (a, b) {
                    return ((map[b] && map[b].ts) || 0) - ((map[a] && map[a].ts) || 0);
                });
                var trimmed = {};
                for (var i = 0; i < SCROLL_MEMORY_MAX_ENTRIES; i++) {
                    trimmed[keys[i]] = map[keys[i]];
                }
                state.savedScrollByKey = trimmed;
                map = trimmed;
            }
            if (typeof sessionStorage !== 'undefined') {
                sessionStorage.setItem(SCROLL_MEMORY_KEY, JSON.stringify(map));
            }
        });
    }

    function schedulePersistScrollMemory() {
        if (state.scrollPersistTimer) {
            clearTimeout(state.scrollPersistTimer);
        }
        state.scrollPersistTimer = setTimeout(function () {
            state.scrollPersistTimer = null;
            persistScrollMemory();
        }, 120);
    }

    function saveBrowseScroll(forceKey, explicitY, forceAllowZero, anchorObj) {
        loadScrollMemory();
        var key = (typeof forceKey === 'string' && forceKey) ? forceKey : (state.lastBrowseKey || getBrowseScrollKey(window.location.href));
        if (!key || state.scrollRestoring) return;
        var y = Math.max(0, Math.round(explicitY !== undefined ? explicitY : readCurrentScrollY()));
        var now = Date.now();
        var prev = state.savedScrollByKey[key];
        if (!forceAllowZero && prev && prev.y > 100 && y <= 60) {
            var leavingRecent = (now - (state.navLeavingAtMs || 0)) < 1500;
            var restoringRecent = !state.userScrolledSinceRestore && (now - (state.lastRestoreStartedMs || 0)) < 1800;
            if (leavingRecent || restoringRecent) {
                return;
            }
        }
        var nextRec = { y: y, ts: now };
        if (anchorObj && anchorObj.videoId) {
            nextRec.anchor = anchorObj;
        } else if (prev && prev.anchor && Math.abs(prev.y - y) < 80) {
            nextRec.anchor = prev.anchor;
        }
        var prevVid = (prev && prev.anchor && prev.anchor.videoId) || '';
        var nextVid = (nextRec.anchor && nextRec.anchor.videoId) || '';
        if (prev && prev.y === nextRec.y && prevVid === nextVid && (now - (prev.ts || 0)) < 2000) {
            state.lastBrowseKey = key;
            return;
        }
        state.savedScrollByKey[key] = nextRec;
        state.lastBrowseKey = key;
        state.lastScrollSaveMs = now;
        schedulePersistScrollMemory();
    }

    function cancelScrollRestore() {
        state.scrollRestoreToken = (state.scrollRestoreToken || 0) + 1;
        var timers = state.scrollRestoreTimers || [];
        for (var i = 0; i < timers.length; i++) {
            clearTimeout(timers[i]);
        }
        state.scrollRestoreTimers = [];
        state.scrollRestoring = false;
        state.scrollRestoreTargetKey = '';
    }

    function scrollWindowInstant(y) {
        try {
            window.scrollTo({ top: y, left: 0, behavior: 'instant' });
        } catch (_e) {
            window.scrollTo(0, y);
        }
    }

    function scheduleScrollRestore(targetKey) {
        loadScrollMemory();
        if (!targetKey) return;
        // Avoid restarting timers when popstate + yt-navigate-finish + state-navigateend fire together
        if (state.scrollRestoring && state.scrollRestoreTargetKey === targetKey) {
            return;
        }
        var entry = state.savedScrollByKey && state.savedScrollByKey[targetKey];
        if (!entry || !isFinite(entry.y) || entry.y < SCROLL_RESTORE_MIN_Y) return;
        if (entry.ts && (Date.now() - entry.ts) > SCROLL_MEMORY_MAX_AGE_MS) return;

        var targetY = Math.round(entry.y);
        var anchor = entry.anchor || null;
        cancelScrollRestore();
        var token = state.scrollRestoreToken;
        state.scrollRestoring = true;
        state.scrollRestoreTargetKey = targetKey;
        state.userScrolledSinceRestore = false;
        state.lastRestoreStartedMs = Date.now();
        var timers = [];

        for (var i = 0; i < SCROLL_RESTORE_DELAYS.length; i++) {
            (function (idx, delayMs) {
                var tid = setTimeout(function () {
                    if (state.scrollRestoreToken !== token) return;
                    if (state.lastBrowseKey && state.lastBrowseKey !== targetKey) {
                        cancelScrollRestore();
                        return;
                    }
                    if (getBrowseScrollKey(window.location.href) !== targetKey) {
                        cancelScrollRestore();
                        return;
                    }

                    var curY = readCurrentScrollY();
                    var isLastTick = (idx === SCROLL_RESTORE_DELAYS.length - 1);

                    // 1. Best case: exact tapped video card is in DOM — align once to its pixel offset
                    if (anchor) {
                        var anchorY = findAnchorTargetY(anchor);
                        if (anchorY !== null) {
                            if (Math.abs(curY - anchorY) > 48) {
                                scrollWindowInstant(anchorY);
                            }
                            cancelScrollRestore();
                            return;
                        }
                    }

                    // 2. If browser/YouTube already placed us very close to targetY, do nothing (zero jump)
                    if (Math.abs(curY - targetY) <= 120) {
                        cancelScrollRestore();
                        return;
                    }

                    // 3. Wait quietly until full page height is ready (no stepwise jumps 600 -> 1200 -> 2000!)
                    var maxScroll = getMaxScrollY();
                    if (maxScroll >= targetY - 120 || isLastTick) {
                        var destY = Math.min(targetY, maxScroll);
                        if (destY >= SCROLL_RESTORE_MIN_Y && Math.abs(curY - destY) > 48) {
                            scrollWindowInstant(destY);
                        }
                        cancelScrollRestore();
                        return;
                    }
                }, delayMs);
                timers.push(tid);
            })(i, SCROLL_RESTORE_DELAYS[i]);
        }
        state.scrollRestoreTimers = timers;
    }

    window.__tubeShieldClearScrollRestore = function (explicitKey) {
        safeCall(function () {
            loadScrollMemory();
            cancelScrollRestore();
            state.navLeavingAtMs = 0;
            state.lastRestoreStartedMs = 0;
            if (typeof explicitKey === 'string' && explicitKey) {
                delete state.savedScrollByKey[explicitKey];
            } else {
                var curKey = state.lastBrowseKey || getBrowseScrollKey(window.location.href);
                if (curKey) delete state.savedScrollByKey[curKey];
            }
            persistScrollMemory();
        });
    };

    function installNavigationHooks() {
        if (state.navHookInstalled) return;
        state.navHookInstalled = true;

        var resolveUrlArg = function (urlArg) {
            if (urlArg === undefined || urlArg === null || urlArg === '') return window.location.href;
            try {
                return new URL(String(urlArg), window.location.href).href;
            } catch (_e) {
                return window.location.href;
            }
        };

        var notify = function (source) {
            state.cachedVideo = null;
            state.cachedPlayer = null;
            syncShortsChromeMode();

            var prevUrl = state.lastTrackedUrl || '';
            var newUrl = window.location.href;
            var wasWatch = !!(state.lastWasWatchPage || isWatchOrShortsUrl(prevUrl));
            var isNowWatch = isWatchOrShortsUrl(newUrl);
            var newKey = getBrowseScrollKey(newUrl);

            state.lastTrackedUrl = newUrl;
            state.lastWasWatchPage = isNowWatch;
            state.lastBrowseKey = newKey || '';

            if (isNowWatch) {
                cancelScrollRestore();
                checkVideoId(false);
                handleVideoAds(false);
                setTimeout(function () {
                    checkVideoId(false);
                    handleVideoAds(false);
                    checkPlaybackState();
                }, 30);
                setTimeout(function () {
                    handleVideoAds(false);
                    checkPlaybackState();
                }, 120);
            } else if (newKey && (wasWatch || source === 'popstate')) {
                scheduleScrollRestore(newKey);
            }

            setTimeout(function () {
                checkVideoId(false);
                reportWatchHistory(false);
                injectInYouTubeQualityControls();
            }, 250);

            setTimeout(function () {
                var idleScan = function () {
                    if (!isScrollingRecently()) {
                        countHiddenBanners();
                        if (state.config.hideShorts) syncShortsVisibility();
                    }
                };
                if (typeof window.requestIdleCallback === 'function') {
                    window.requestIdleCallback(idleScan, { timeout: 800 });
                } else {
                    idleScan();
                }
            }, isNowWatch ? 900 : 250);
        };

        window.addEventListener('yt-navigate-finish', function () { notify('yt-navigate-finish'); }, true);
        window.addEventListener('popstate', function () {
            if (state.lastWasWatchPage) {
                reportWatchHistory(true);
            }
            notify('popstate');
        }, true);
        window.addEventListener('state-navigateend', function () { notify('state-navigateend'); }, true);
        window.addEventListener('pageshow', function (ev) {
            if (ev && ev.persisted) {
                var curKey = getBrowseScrollKey(window.location.href);
                if (curKey && state.lastWasWatchPage) {
                    state.lastWasWatchPage = false;
                    scheduleScrollRestore(curKey);
                } else if (curKey && state.savedScrollByKey && state.savedScrollByKey[curKey] &&
                    state.savedScrollByKey[curKey].y >= SCROLL_RESTORE_MIN_Y &&
                    readCurrentScrollY() <= 60) {
                    scheduleScrollRestore(curKey);
                }
            }
        }, true);

        safeCall(function () {
            var origPush = history.pushState;
            var origReplace = history.replaceState;
            history.pushState = function () {
                var prevUrl = state.lastTrackedUrl || window.location.href;
                var nextUrl = resolveUrlArg(arguments[2]);
                if (nextUrl !== prevUrl) {
                    if (state.lastWasWatchPage) {
                        reportWatchHistory(true);
                    }
                    var prevKey = getBrowseScrollKey(prevUrl);
                    if (prevKey) {
                        saveBrowseScroll(prevKey, readCurrentScrollY(), false);
                        if (isWatchOrShortsUrl(nextUrl)) {
                            state.navLeavingAtMs = Date.now();
                        }
                    }
                }
                var r = origPush.apply(this, arguments);
                notify('pushState');
                return r;
            };
            history.replaceState = function () {
                var prevUrl = state.lastTrackedUrl || window.location.href;
                var nextUrl = resolveUrlArg(arguments[2]);
                if (nextUrl !== prevUrl) {
                    if (state.lastWasWatchPage) {
                        reportWatchHistory(true);
                    }
                    var prevKey = getBrowseScrollKey(prevUrl);
                    if (prevKey) {
                        saveBrowseScroll(prevKey, readCurrentScrollY(), false);
                        if (isWatchOrShortsUrl(nextUrl)) {
                            state.navLeavingAtMs = Date.now();
                        }
                    }
                }
                var r = origReplace.apply(this, arguments);
                notify('replaceState');
                return r;
            };
        });
    }

    function scheduleAdCheck() {
        if (state.adCheckPending) return;
        state.adCheckPending = true;
        setTimeout(function () {
            state.adCheckPending = false;
            handleVideoAds();
        }, 0);
    }

    function observeFeedCardsForReveal() {
        if (!state.config.animationsEnabled || typeof IntersectionObserver === 'undefined') {
            return;
        }
        safeCall(function () {
            if (!state.revealObserver) {
                state.revealObserver = new IntersectionObserver(function (entries) {
                    for (var i = 0; i < entries.length; i++) {
                        var entry = entries[i];
                        if (entry.isIntersecting) {
                            var el = entry.target;
                            el.classList.remove('ts-reveal-pending');
                            el.classList.add('ts-reveal-in');
                            state.revealObserver.unobserve(el);
                        }
                    }
                }, { rootMargin: '120px 0px', threshold: 0.01 });
            }

            var skipHide = !!(state.scrollRestoring || (Date.now() - (state.lastRestoreStartedMs || 0)) < 800);
            var vh = window.innerHeight || 800;
            var cards = document.querySelectorAll('ytm-video-with-context-renderer:not([data-ts-revealed]), ytm-compact-video-renderer:not([data-ts-revealed])');
            if (cards.length === 0) return;

            // Read phase first (zero interleaved layout reflows at 120Hz)
            var isVisible = new Array(cards.length);
            for (var r = 0; r < cards.length; r++) {
                isVisible[r] = skipHide || (cards[r].getBoundingClientRect().top < vh + 60);
            }

            // Write phase second
            for (var j = 0; j < cards.length; j++) {
                var card = cards[j];
                card.setAttribute('data-ts-revealed', '1');
                if (isVisible[j]) {
                    card.classList.add('ts-reveal-in');
                } else {
                    card.classList.add('ts-reveal-pending');
                    state.revealObserver.observe(card);
                }
            }
        });
    }

    function runIdleDomScan() {
        var now = Date.now();
        if (isScrollingRecently() || (now - state.lastDomScanMs) < 1800) return;
        state.lastDomScanMs = now;
        var scan = function () {
            if (isScrollingRecently()) return;
            countHiddenBanners();
            if (state.config.hideShorts) syncShortsVisibility();
            injectInYouTubeQualityControls();
            observeFeedCardsForReveal();
        };
        if (typeof window.requestIdleCallback === 'function') {
            window.requestIdleCallback(scan, { timeout: 600 });
        } else {
            scan();
        }
    }

    function mutationLooksAdRelated(mutations) {
        var menuAppeared = false;
        var adRelated = false;
        var isWatch = state.lastWasWatchPage;
        var limit = mutations.length;
        for (var i = 0; i < limit; i++) {
            if (adRelated && menuAppeared) break;
            var m = mutations[i];
            if (m.type === 'attributes') {
                var t = m.target;
                if (t && (t.id === 'movie_player' || t.id === 'shorts-player')) { adRelated = true; continue; }
                var cls = (t && typeof t.className === 'string') ? t.className : '';
                if (cls.indexOf('ad-showing') !== -1 ||
                    cls.indexOf('ad-interrupting') !== -1 ||
                    cls.indexOf('ytp-ad') !== -1) {
                    adRelated = true;
                }
            } else if ((isWatch || i < 60) && m.addedNodes && m.addedNodes.length > 0) {
                for (var j = 0; j < m.addedNodes.length && j < 32; j++) {
                    var node = m.addedNodes[j];
                    if (!node || node.nodeType !== 1) continue;
                    var tag = (node.tagName || '').toLowerCase();
                    if (tag === 'video' || tag === 'ytm-player' || tag === 'ytm-player-ad-overlay' ||
                        node.id === 'movie_player' || node.id === 'shorts-player') {
                        adRelated = true;
                        continue;
                    }
                    if (tag === 'ytm-menu-popup-renderer' || tag === 'ytm-action-sheet-renderer' || tag === 'tp-yt-paper-listbox') {
                        menuAppeared = true;
                        continue;
                    }
                    var nc = (typeof node.className === 'string') ? node.className : '';
                    if (nc.indexOf('ytp-ad') !== -1 || nc.indexOf('ytp-skip') !== -1 ||
                        nc.indexOf('ad-showing') !== -1 || nc.indexOf('ad-interrupting') !== -1 ||
                        nc.indexOf('html5-video-player') !== -1) {
                        adRelated = true;
                    }
                }
            }
        }
        if (menuAppeared) {
            setTimeout(injectInYouTubeQualityControls, 60);
        }
        return adRelated;
    }

    function startWatchers() {
        if (!state.scrollHookInstalled) {
            state.scrollHookInstalled = true;
            // Ultra-lightweight scroll listener for locked 60/90/120Hz (zero URL parse / JSON / storage I/O mid-scroll)
            var markScroll = function () {
                state.lastScrollMs = Date.now();
                if (state.scrollRestoring || !state.lastBrowseKey) return;
                if (state.lastScrollSaveTimer) {
                    clearTimeout(state.lastScrollSaveTimer);
                }
                state.lastScrollSaveTimer = setTimeout(function () {
                    state.lastScrollSaveTimer = null;
                    if (!state.scrollRestoring && state.lastBrowseKey) {
                        saveBrowseScroll(state.lastBrowseKey, readCurrentScrollY(), !!state.userScrolledSinceRestore, null);
                    }
                }, 260);
            };
            var pullStartY = -1;
            var onUserScrollIntent = function (ev) {
                state.lastScrollMs = Date.now();
                state.userScrolledSinceRestore = true;
                if (state.scrollRestoring) {
                    cancelScrollRestore();
                }
                if (pullStartY >= 0 && ev && ev.touches && ev.touches.length === 1 && state.lastBrowseKey === '/') {
                    var delta = ev.touches[0].clientY - pullStartY;
                    if (delta > 50 && readCurrentScrollY() <= 5) {
                        pullStartY = -1;
                        if (typeof window.__tubeShieldAllowFreshHome === 'function') {
                            window.__tubeShieldAllowFreshHome();
                        }
                    }
                }
            };
            var onPointerDown = function (ev) {
                if (state.scrollRestoring) {
                    state.userScrolledSinceRestore = true;
                    cancelScrollRestore();
                }
                pullStartY = (ev && ev.touches && ev.touches.length === 1 && state.lastBrowseKey === '/' && readCurrentScrollY() <= 5)
                    ? ev.touches[0].clientY
                    : -1;
                var target = ev && ev.target;
                if (!target || typeof target.closest !== 'function') return;
                if (!state.lastBrowseKey) return;
                var videoLink = target.closest(
                    'a[href*="/watch"], a[href*="/shorts/"], a[href*="/live/"], ' +
                    VIDEO_CARD_CONTAINER_SELECTOR
                );
                if (videoLink) {
                    var y = readCurrentScrollY();
                    if (y > 0) {
                        state.navLeavingAtMs = Date.now();
                        saveBrowseScroll(state.lastBrowseKey, y, false, captureAnchorFromElement(target));
                    }
                }
            };
            var onClickCapture = function (ev) {
                var target = ev && ev.target;
                if (!target || typeof target.closest !== 'function') return;
                var homeLogo = target.closest(
                    'ytm-topbar-logo-renderer, a.mobile-topbar-header-endpoint[href="/"], ytm-pivot-bar-item-renderer a[href="/"]'
                );
                if (homeLogo) {
                    if (typeof window.__tubeShieldAllowFreshHome === 'function') {
                        window.__tubeShieldAllowFreshHome();
                    }
                    window.__tubeShieldClearScrollRestore('/');
                    return;
                }
                var pivotTab = target.closest('ytm-pivot-bar-item-renderer');
                if (pivotTab) {
                    var tabLabel = (pivotTab.textContent || '').trim().toLowerCase();
                    if (tabLabel === 'home' || tabLabel === 'होम') {
                        if (typeof window.__tubeShieldAllowFreshHome === 'function') {
                            window.__tubeShieldAllowFreshHome();
                        }
                        window.__tubeShieldClearScrollRestore('/');
                        return;
                    }
                }
                var curKey = state.lastBrowseKey || getBrowseScrollKey(window.location.href);
                if (!curKey) return;
                if ((Date.now() - (state.navLeavingAtMs || 0)) < 600) return;
                var videoLink = target.closest('a[href*="/watch"], a[href*="/shorts/"], a[href*="/live/"]');
                if (videoLink) {
                    var y = readCurrentScrollY();
                    if (y > 0) {
                        state.navLeavingAtMs = Date.now();
                        saveBrowseScroll(curKey, y, false, captureAnchorFromElement(videoLink));
                    }
                }
            };
            window.addEventListener('scroll', markScroll, { passive: true, capture: true });
            window.addEventListener('touchmove', onUserScrollIntent, { passive: true, capture: true });
            window.addEventListener('wheel', onUserScrollIntent, { passive: true, capture: true });
            document.addEventListener('touchstart', onPointerDown, { passive: true, capture: true });
            document.addEventListener('click', onClickCapture, true);
        }

        if (!state.observer && typeof MutationObserver !== 'undefined') {
            state.observer = new MutationObserver(function (mutations) {
                if (mutationLooksAdRelated(mutations)) {
                    scheduleAdCheck();
                }
            });
            var root = document.documentElement || document.body;
            if (root) {
                state.observer.observe(root, {
                    childList: true,
                    subtree: true,
                    attributes: true,
                    attributeFilter: ['class']
                });
            }
        }

        if (!state.timerId) {
            state.timerId = setInterval(function () {
                if (isNativeAudioOnlyActive()) {
                    silenceAllWebVideos();
                }
                var scrolling = isScrollingRecently();
                if (!scrolling || state.adActive) {
                    handleVideoAds(true);
                }
                if (state.segments && state.segments.length > 0) {
                    handleSponsorSegments();
                }
                if (!scrolling) {
                    runIdleDomScan();
                    checkVideoId(false);
                    checkPlaybackState();
                }
            }, 850);
        }
    }

    function installVoiceSearchHook() {
        if (state.voiceHookInstalled) return;
        state.voiceHookInstalled = true;
        document.addEventListener('click', function (event) {
            if (!window.TubeShieldBridge || typeof window.TubeShieldBridge.openVoiceSearch !== 'function') return;
            var target = event.target;
            if (!target || typeof target.closest !== 'function') return;
            var btn = target.closest(
                'button[aria-label*="voice" i], ' +
                'button[title*="voice" i], ' +
                'button[aria-label*="बोलकर"], ' +
                'button[aria-label*="आवाज"], ' +
                'ytm-searchbox button[id*="voice" i], ' +
                '#voice-search-button, ' +
                '.voice-search-button, ' +
                '[role="button"][aria-label*="voice" i]'
            );
            if (!btn) return;
            var label = ((btn.getAttribute && (btn.getAttribute('aria-label') || btn.getAttribute('title'))) || '').toLowerCase();
            var cls = (typeof btn.className === 'string' ? btn.className : '').toLowerCase();
            var id = (btn.id || '').toLowerCase();
            if (
                label.indexOf('voice') === -1 &&
                label.indexOf('बोलकर') === -1 &&
                label.indexOf('आवाज') === -1 &&
                cls.indexOf('voice-search') === -1 &&
                id.indexOf('voice-search') === -1
            ) {
                return;
            }
            event.preventDefault();
            event.stopPropagation();
            if (typeof event.stopImmediatePropagation === 'function') {
                event.stopImmediatePropagation();
            }
            window.TubeShieldBridge.openVoiceSearch();
        }, true);
    }

    function ensureThemesSynced() {
        syncLiquidGlassCss();
        syncGoldenThemeCss();
        syncCosmeticCss();
        syncShortsChromeMode();
    }

    window.__tubeShieldEnsureThemes = ensureThemesSynced;

    window.__tubeShieldGetDiag = function () {
        var diag = {
            booted: !!window.__tubeShieldBooted,
            docStart: !!window.__tubeShieldJsonDocStartInstalled,
            goldCfg: !!(state.config && state.config.goldTheme),
            goldAttr: null,
            hasGoldStyle: false,
            fetchPatched: !!(typeof window.fetch === 'function' && window.fetch.toString().indexOf('__ts') !== -1) || !!window.__tubeShieldJsonDocStartInstalled || !!state.jsonHookInstalled,
            xhrPatched: !!window.__tubeShieldJsonDocStartInstalled || !!state.jsonHookInstalled,
            url: '',
            videoId: state.currentVideoId || '',
            adActive: !!state.adActive,
            adClass: false,
            adClassRaw: '',
            adSkipAttempts: state.adSkipAttempts || 0,
            video: null,
            statsForNerds: null,
            netLog: []
        };
        safeCall(function () {
            diag.url = String(window.location.href || '').slice(0, 140);
            if (document.documentElement) {
                diag.goldAttr = document.documentElement.getAttribute('data-ts-gold');
            }
            diag.hasGoldStyle = !!document.getElementById('tubeshield-gold-css');
            var player = getPlayerElement();
            if (player) {
                diag.adClass = !!(player.classList.contains('ad-showing') || player.classList.contains('ad-interrupting'));
                diag.adClassRaw = typeof player.className === 'string' ? player.className.slice(0, 120) : '';
                if (typeof player.getStatsForNerds === 'function') {
                    var sfn = player.getStatsForNerds();
                    if (sfn && typeof sfn === 'object') {
                        diag.statsForNerds = {
                            res: sfn.resolution || '',
                            buf: sfn.buffer_health_seconds || sfn.bufferHealth || '',
                            bw: sfn.bandwidth_kbps || sfn.bandwidth || '',
                            dbg: String(sfn.debug_info || '').slice(0, 80)
                        };
                    }
                }
            }
            var video = getMainVideo();
            if (video) {
                var bufEnd = 0;
                try {
                    if (video.buffered && video.buffered.length > 0) {
                        bufEnd = Math.round(video.buffered.end(video.buffered.length - 1) * 100) / 100;
                    }
                } catch (_b) {}
                diag.video = {
                    readyState: video.readyState,
                    networkState: video.networkState,
                    currentTime: isFinite(video.currentTime) ? Math.round(video.currentTime * 100) / 100 : -1,
                    duration: isFinite(video.duration) ? Math.round(video.duration * 100) / 100 : -1,
                    paused: !!video.paused,
                    muted: !!video.muted,
                    playbackRate: video.playbackRate,
                    bufferedEnd: bufEnd,
                    errorCode: video.error ? video.error.code : 0,
                    errorMsg: (video.error && video.error.message) ? String(video.error.message).slice(0, 80) : ''
                };
            }
            if (Array.isArray(window.__tsNetLog)) {
                diag.netLog = window.__tsNetLog.slice(-10);
            }
        });
        return JSON.stringify(diag);
    };

    // Bootstrap
    loadScrollMemory();
    state.lastTrackedUrl = window.location.href;
    state.lastWasWatchPage = isWatchOrShortsUrl(window.location.href);
    state.lastBrowseKey = getBrowseScrollKey(window.location.href) || '';
    installNavigationHooks();
    installVoiceSearchHook();
    syncShortsChromeMode();
    if (window.__TUBESHIELD_INIT__) {
        applyConfig(window.__TUBESHIELD_INIT__);
    } else {
        syncCosmeticCss();
    }
    if (document.documentElement) {
        window.__tubeShieldBooted = true;
    }
    if (!state.themeResyncBound && typeof document.addEventListener === 'function') {
        state.themeResyncBound = true;
        var resyncIfMissing = function () {
            if ((state.config.goldTheme && (!document.getElementById('tubeshield-gold-css') ||
                (document.documentElement && document.documentElement.getAttribute('data-ts-gold') !== 'true'))) ||
                (state.config.liquidGlass && !document.getElementById('tubeshield-liquid-glass-css')) ||
                (state.config.masterEnabled && state.config.blockBanners && state.config.cssText && !document.getElementById('tubeshield-cosmetic-css'))) {
                ensureThemesSynced();
            }
            if (document.documentElement && !window.__tubeShieldBooted) {
                window.__tubeShieldBooted = true;
            }
        };
        document.addEventListener('DOMContentLoaded', resyncIfMissing);
        if (typeof window.addEventListener === 'function') {
            window.addEventListener('load', resyncIfMissing);
        }
    }
    startWatchers();
    if (state.lastWasWatchPage) {
        handleVideoAds();
    } else {
        safeCall(function () {
            var curKey = state.lastBrowseKey;
            if (!curKey || readCurrentScrollY() > 60) return;
            var isBackForward = false;
            if (typeof performance !== 'undefined' && typeof performance.getEntriesByType === 'function') {
                var navEntries = performance.getEntriesByType('navigation');
                if (navEntries && navEntries[0] && navEntries[0].type === 'back_forward') {
                    isBackForward = true;
                }
            }
            var fromWatchRef = !!(document.referrer && isWatchOrShortsUrl(document.referrer));
            if (isBackForward || fromWatchRef) {
                scheduleScrollRestore(curKey);
            }
        });
    }
})();
