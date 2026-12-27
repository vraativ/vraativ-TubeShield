/* TubeShield document-start background playback & theme guard.
 * Runs synchronously BEFORE any YouTube script executes so:
 * 1) visibilitychange listeners never observe a hidden page while background audio is on.
 * 2) window.matchMedia('(prefers-color-scheme: ...)') matches TubeShield's Light/Dark setting.
 */
(function () {
    'use strict';

    if (window.__tubeShieldBgDocStartInstalled) return;
    window.__tubeShieldBgDocStartInstalled = true;
    if (typeof window.__tubeShieldBgEnabled !== 'boolean') {
        window.__tubeShieldBgEnabled = true;
    }
    if (typeof window.__tubeShieldDarkMode !== 'boolean') {
        window.__tubeShieldDarkMode = false;
    }

    function isBgEnabled() {
        if (window.__tubeShieldState &&
            window.__tubeShieldState.config &&
            typeof window.__tubeShieldState.config.backgroundAudio === 'boolean') {
            return window.__tubeShieldState.config.backgroundAudio;
        }
        return window.__tubeShieldBgEnabled !== false;
    }

    function isDarkMode() {
        if (window.__tubeShieldState &&
            window.__tubeShieldState.config &&
            typeof window.__tubeShieldState.config.darkMode === 'boolean') {
            return window.__tubeShieldState.config.darkMode;
        }
        return window.__tubeShieldDarkMode === true;
    }

    // ---- Override prefers-color-scheme via matchMedia before YouTube boots ----
    try {
        var origMatchMedia = window.matchMedia ? window.matchMedia.bind(window) : null;
        var colorSchemeListeners = [];

        function getColorSchemeMatch(query) {
            if (!query || typeof query !== 'string') return null;
            var q = query.toLowerCase().replace(/\s+/g, '');
            if (q.indexOf('prefers-color-scheme:dark') !== -1) return isDarkMode();
            if (q.indexOf('prefers-color-scheme:light') !== -1) return !isDarkMode();
            return null;
        }

        function makeFakeMediaQueryList(query, baseList) {
            var listeners = [];
            var entry = { query: query, listeners: listeners };
            colorSchemeListeners.push(entry);

            var fake = {
                media: query,
                onchange: null,
                get matches() {
                    var forced = getColorSchemeMatch(query);
                    return forced !== null ? forced : (baseList ? baseList.matches : false);
                },
                addEventListener: function (type, fn) {
                    if (type === 'change' && typeof fn === 'function' && listeners.indexOf(fn) === -1) {
                        listeners.push(fn);
                    }
                },
                removeEventListener: function (type, fn) {
                    if (type === 'change') {
                        var idx = listeners.indexOf(fn);
                        if (idx !== -1) listeners.splice(idx, 1);
                    }
                },
                addListener: function (fn) {
                    if (typeof fn === 'function' && listeners.indexOf(fn) === -1) {
                        listeners.push(fn);
                    }
                },
                removeListener: function (fn) {
                    var idx = listeners.indexOf(fn);
                    if (idx !== -1) listeners.splice(idx, 1);
                },
                dispatchEvent: function () { return true; }
            };
            entry.mql = fake;
            return fake;
        }

        if (origMatchMedia) {
            window.matchMedia = function (query) {
                var forced = getColorSchemeMatch(query);
                var base = null;
                try { base = origMatchMedia(query); } catch (_e) {}
                if (forced !== null) {
                    return makeFakeMediaQueryList(query, base);
                }
                return base;
            };
        }

        window.__tubeShieldNotifyColorScheme = function (dark) {
            window.__tubeShieldDarkMode = !!dark;
            for (var i = 0; i < colorSchemeListeners.length; i++) {
                var entry = colorSchemeListeners[i];
                var m = getColorSchemeMatch(entry.query);
                if (m === null) continue;
                var ev = { matches: m, media: entry.query };
                try {
                    if (entry.mql && typeof entry.mql.onchange === 'function') {
                        entry.mql.onchange(ev);
                    }
                } catch (_e1) {}
                for (var j = 0; j < entry.listeners.length; j++) {
                    try { entry.listeners[j](ev); } catch (_e2) {}
                }
            }
        };
    } catch (_e) {}

    // ---- Keep Page Visibility API visible when Background Audio is enabled ----
    try {
        var proto = Document.prototype;
        var origHidden = Object.getOwnPropertyDescriptor(proto, 'hidden');
        var origVisState = Object.getOwnPropertyDescriptor(proto, 'visibilityState');
        var origWebkitHidden = Object.getOwnPropertyDescriptor(proto, 'webkitHidden');
        var origWebkitVisState = Object.getOwnPropertyDescriptor(proto, 'webkitVisibilityState');

        Object.defineProperty(proto, 'hidden', {
            configurable: true,
            get: function () {
                if (isBgEnabled()) return false;
                return origHidden && origHidden.get ? origHidden.get.call(this) : false;
            }
        });

        Object.defineProperty(proto, 'visibilityState', {
            configurable: true,
            get: function () {
                if (isBgEnabled()) return 'visible';
                return origVisState && origVisState.get ? origVisState.get.call(this) : 'visible';
            }
        });

        if (origWebkitHidden) {
            Object.defineProperty(proto, 'webkitHidden', {
                configurable: true,
                get: function () {
                    if (isBgEnabled()) return false;
                    return origWebkitHidden.get ? origWebkitHidden.get.call(this) : false;
                }
            });
        }

        if (origWebkitVisState) {
            Object.defineProperty(proto, 'webkitVisibilityState', {
                configurable: true,
                get: function () {
                    if (isBgEnabled()) return 'visible';
                    return origWebkitVisState.get ? origWebkitVisState.get.call(this) : 'visible';
                }
            });
        }

        var origHasFocus = proto.hasFocus;
        proto.hasFocus = function () {
            if (isBgEnabled()) return true;
            return origHasFocus ? origHasFocus.call(this) : true;
        };

        var swallowVisibilityEvent = function (ev) {
            if (!isBgEnabled()) return;
            ev.stopImmediatePropagation();
            if (typeof ev.stopPropagation === 'function') ev.stopPropagation();
        };

        ['visibilitychange', 'webkitvisibilitychange', 'freeze', 'pagehide'].forEach(function (name) {
            document.addEventListener(name, swallowVisibilityEvent, true);
            window.addEventListener(name, swallowVisibilityEvent, true);
        });

        window.addEventListener('blur', function (ev) {
            if (!isBgEnabled()) return;
            if (ev && ev.target === window) {
                ev.stopImmediatePropagation();
            }
        }, true);
    } catch (_e) {}
})();
