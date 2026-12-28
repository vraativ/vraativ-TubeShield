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

    // ---- Document-start Player JSON Ad Stripper (prevents cold first-video pre-roll stall) ----
    try {
        if (!window.__tubeShieldJsonDocStartInstalled) {
            window.__tubeShieldJsonDocStartInstalled = true;
            if (typeof window.__tubeShieldDeepJsonStrip !== 'boolean') {
                window.__tubeShieldDeepJsonStrip = true;
            }

            var AD_KEYS = ['adPlacements', 'playerAds', 'adSlots', 'adBreakHeartbeatParams'];

            function isDeepJsonStripEnabled() {
                if (window.__tubeShieldState &&
                    window.__tubeShieldState.config &&
                    typeof window.__tubeShieldState.config.masterEnabled === 'boolean' &&
                    typeof window.__tubeShieldState.config.deepJsonStrip === 'boolean') {
                    return !!(window.__tubeShieldState.config.masterEnabled && window.__tubeShieldState.config.deepJsonStrip);
                }
                return window.__tubeShieldDeepJsonStrip !== false;
            }

            function stripAdFieldsEarly(obj) {
                if (!obj || typeof obj !== 'object') return false;
                var stripped = false;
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
                return stripped;
            }

            function shouldInspectPlayerUrlEarly(url) {
                if (!url || typeof url !== 'string') return false;
                return url.indexOf('/youtubei/v1/player') !== -1 &&
                    url.indexOf('/ad_break') === -1;
            }

            function notifyFormatCapture(data) {
                try {
                    if (typeof window.__tubeShieldCaptureFormats === 'function') {
                        window.__tubeShieldCaptureFormats(data);
                    }
                } catch (_e) {}
            }

            // Intercept inline ytInitialPlayerResponse assignments during initial HTML parse
            try {
                var existingDesc = Object.getOwnPropertyDescriptor(window, 'ytInitialPlayerResponse');
                if (!existingDesc || existingDesc.configurable !== false) {
                    var initialPrVal = window.ytInitialPlayerResponse;
                    if (initialPrVal && typeof initialPrVal === 'object') {
                        if (isDeepJsonStripEnabled()) {
                            stripAdFieldsEarly(initialPrVal);
                        }
                    }
                    Object.defineProperty(window, 'ytInitialPlayerResponse', {
                        configurable: true,
                        enumerable: true,
                        get: function () {
                            return initialPrVal;
                        },
                        set: function (val) {
                            if (val && typeof val === 'object') {
                                if (isDeepJsonStripEnabled()) {
                                    stripAdFieldsEarly(val);
                                }
                                notifyFormatCapture(val);
                            }
                            initialPrVal = val;
                        }
                    });
                }
            } catch (_e) {}

            // Hook window.fetch before YouTube caches a reference
            if (typeof window.fetch === 'function') {
                var origFetch = window.fetch;
                window.fetch = function () {
                    var args = arguments;
                    var reqUrl = '';
                    try {
                        if (typeof args[0] === 'string') reqUrl = args[0];
                        else if (args[0] && typeof args[0].url === 'string') reqUrl = args[0].url;
                    } catch (_e) {}

                    var promise = origFetch.apply(this, args);
                    if (!shouldInspectPlayerUrlEarly(reqUrl)) {
                        return promise;
                    }

                    return promise.then(function (response) {
                        try {
                            var cloned = response.clone();
                            var contentType = (cloned.headers.get('content-type') || '').toLowerCase();
                            if (contentType.indexOf('application/json') === -1) {
                                return response;
                            }
                            return cloned.json().then(function (data) {
                                notifyFormatCapture(data);
                                if (isDeepJsonStripEnabled() && stripAdFieldsEarly(data)) {
                                    var bodyStr = JSON.stringify(data);
                                    var newHeaders = new Headers(response.headers);
                                    newHeaders.delete('content-length');
                                    newHeaders.delete('content-encoding');
                                    return new Response(bodyStr, {
                                        status: response.status,
                                        statusText: response.statusText,
                                        headers: newHeaders
                                    });
                                }
                                return response;
                            }).catch(function () {
                                return response;
                            });
                        } catch (_e) {
                            return response;
                        }
                    });
                };
            }

            // Hook XMLHttpRequest before YouTube caches prototypes/descriptors
            try {
                var origOpen = XMLHttpRequest.prototype.open;
                var origResponseText = Object.getOwnPropertyDescriptor(XMLHttpRequest.prototype, 'responseText');
                var origResponse = Object.getOwnPropertyDescriptor(XMLHttpRequest.prototype, 'response');

                XMLHttpRequest.prototype.open = function (method, url) {
                    this.__tsUrl = typeof url === 'string' ? url : '';
                    this.__tsRawLen = -1;
                    this.__tsCachedText = null;
                    return origOpen.apply(this, arguments);
                };

                if (origResponseText && origResponseText.get) {
                    Object.defineProperty(XMLHttpRequest.prototype, 'responseText', {
                        configurable: true,
                        get: function () {
                            var raw = origResponseText.get.call(this);
                            if (this.readyState === 4 &&
                                shouldInspectPlayerUrlEarly(this.__tsUrl) &&
                                typeof raw === 'string' &&
                                raw.length > 0) {
                                if (this.__tsRawLen === raw.length && typeof this.__tsCachedText === 'string') {
                                    return this.__tsCachedText;
                                }
                                try {
                                    var parsed = JSON.parse(raw);
                                    notifyFormatCapture(parsed);
                                    var outText = raw;
                                    if (isDeepJsonStripEnabled() && stripAdFieldsEarly(parsed)) {
                                        outText = JSON.stringify(parsed);
                                    }
                                    this.__tsRawLen = raw.length;
                                    this.__tsCachedText = outText;
                                    return outText;
                                } catch (_e) {}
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
                            if (this.readyState === 4 &&
                                shouldInspectPlayerUrlEarly(this.__tsUrl) &&
                                raw && typeof raw === 'object') {
                                notifyFormatCapture(raw);
                                if (isDeepJsonStripEnabled()) {
                                    stripAdFieldsEarly(raw);
                                }
                            }
                            return raw;
                        }
                    });
                }
            } catch (_e) {}
        }
    } catch (_e) {}
})();
