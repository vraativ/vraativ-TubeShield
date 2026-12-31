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

        ['visibilitychange', 'webkitvisibilitychange', 'freeze'].forEach(function (name) {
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

            var AD_KEYS = ['adPlacements', 'playerAds', 'adSlots', 'adBreakUrl'];
            var NO_AD_PARAMS = 'eAFgAQ';
            var noAdFallbackIds = {};

            function getNetPathEarly(url) {
                if (!url || typeof url !== 'string') return '';
                var q = url.indexOf('?');
                var base = q !== -1 ? url.slice(0, q) : url;
                var idx = base.indexOf('/youtubei/');
                if (idx !== -1) return base.slice(idx);
                return base.length > 64 ? base.slice(base.length - 64) : base;
            }

            function recordNetLogEarly(entry) {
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

            function isMwebClientEarly(clientName) {
                return clientName === 'MWEB' || clientName === 2;
            }

            function isWebOrMwebClientEarly(clientName) {
                return clientName === 'MWEB' || clientName === 'WEB' || clientName === 2 || clientName === 1;
            }

            function decodeBodySyncEarly(body) {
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

            var origJsonStringify = JSON.stringify;
            var stringifyPatchedVideos = {};
            var stringifyLoggedKeys = {};

            function bytesToHexEarly(bytes, maxLen) {
                if (!bytes) return '';
                var n = Math.min(bytes.length || 0, maxLen || 8);
                var out = '';
                for (var i = 0; i < n; i++) {
                    var h = bytes[i].toString(16);
                    out += (h.length < 2 ? '0' + h : h);
                }
                return out;
            }

            function stripJsonPrefixEarly(str) {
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

            function decodeBytesMaybeCompressedEarly(arrayBuf, contentEncoding) {
                try {
                    var bytes = new Uint8Array(arrayBuf);
                    var enc = (contentEncoding || '').toLowerCase();
                    var isGzip = (bytes.length >= 2 && bytes[0] === 0x1f && bytes[1] === 0x8b) || enc.indexOf('gzip') !== -1;
                    var isDeflate = !isGzip && enc.indexOf('deflate') !== -1;
                    var hex = bytesToHexEarly(bytes, 8);
                    var len = bytes.length;
                    if ((isGzip || isDeflate) && typeof DecompressionStream === 'function' && typeof Response === 'function' && typeof Blob === 'function') {
                        var fmt = isGzip ? 'gzip' : 'deflate';
                        var ds = new DecompressionStream(fmt);
                        var stream = new Blob([bytes]).stream().pipeThrough(ds);
                        return new Response(stream).text().then(function (txt) {
                            return { ok: true, str: stripJsonPrefixEarly(txt), enc: fmt, len: len, hex: hex };
                        }).catch(function (e) {
                            return { ok: false, str: '', enc: fmt, len: len, hex: hex, err: String(e && e.message || e).slice(0, 24) };
                        });
                    }
                    if (enc.indexOf('br') !== -1) {
                        return Promise.resolve({ ok: false, str: '', enc: 'br', len: len, hex: hex, err: 'br_unsupported' });
                    }
                    if (typeof TextDecoder === 'function') {
                        return Promise.resolve({ ok: true, str: stripJsonPrefixEarly(new TextDecoder('utf-8').decode(bytes)), enc: enc || 'plain', len: len, hex: hex });
                    }
                    return Promise.resolve({ ok: false, str: '', enc: enc || 'nodec', len: len, hex: hex, err: 'no_decoder' });
                } catch (e) {
                    return Promise.resolve({ ok: false, str: '', enc: '', len: 0, hex: '', err: String(e && e.message || e).slice(0, 24) });
                }
            }

            // Official uBO-style JSON.stringify hook: patches MWEB get_watch (params="eAFgAQ")
            // and /player (isInlinePlaybackNoAd=true) BEFORE YouTube gzips or wraps in a Request.
            try {
                if (typeof JSON.stringify === 'function' && !window.__tubeShieldStringifyHooked) {
                    window.__tubeShieldStringifyHooked = true;
                    JSON.stringify = function (value) {
                        try {
                            if (value && typeof value === 'object' && !Array.isArray(value) && isDeepJsonStripEnabled()) {
                                var ctxObj = value.context;
                                var clientObj = ctxObj && ctxObj.client;
                                var clientName = clientObj && clientObj.clientName;
                                if (isWebOrMwebClientEarly(clientName)) {
                                    var pr = value.playerRequest;
                                    if (isMwebClientEarly(clientName) && pr && typeof pr === 'object' &&
                                        (pr.videoId || (pr.playbackContext && pr.playbackContext.contentPlaybackContext))) {
                                        var gVid = typeof pr.videoId === 'string' ? pr.videoId : '';
                                        var gPrm = typeof pr.params === 'string' ? pr.params : '';
                                        if (!(gVid && noAdFallbackIds[gVid]) && gPrm.indexOf('YAHIAQ') !== 0 && pr.params !== NO_AD_PARAMS) {
                                            pr.params = NO_AD_PARAMS;
                                            if (gVid) stringifyPatchedVideos[gVid] = Date.now();
                                            var gKey = 'gw:' + gVid;
                                            if (!stringifyLoggedKeys[gKey]) {
                                                stringifyLoggedKeys[gKey] = true;
                                                recordNetLogEarly({
                                                    t: Date.now(),
                                                    p: 'js:get_watch',
                                                    c: String(clientName),
                                                    pa: 1,
                                                    st: 'ok',
                                                    ak: 0,
                                                    s: 0,
                                                    r: 0,
                                                    bt: 'strfy',
                                                    why: 'ok',
                                                    prm: gPrm.slice(0, 8)
                                                });
                                            }
                                        }
                                    } else if (typeof value.videoId === 'string' && value.playbackContext &&
                                        value.playbackContext.contentPlaybackContext &&
                                        typeof value.playbackContext.contentPlaybackContext === 'object') {
                                        var pVid = value.videoId;
                                        var pPrm = typeof value.params === 'string' ? value.params : '';
                                        var cpc = value.playbackContext.contentPlaybackContext;
                                        if (!(pVid && noAdFallbackIds[pVid]) && pPrm.indexOf('YAHIAQ') !== 0 && !cpc.isInlinePlaybackNoAd) {
                                            cpc.isInlinePlaybackNoAd = true;
                                            stringifyPatchedVideos[pVid] = Date.now();
                                            var pKey = 'pl:' + pVid;
                                            if (!stringifyLoggedKeys[pKey]) {
                                                stringifyLoggedKeys[pKey] = true;
                                                recordNetLogEarly({
                                                    t: Date.now(),
                                                    p: 'js:player',
                                                    c: String(clientName),
                                                    pa: 1,
                                                    st: 'ok',
                                                    ak: 0,
                                                    s: 0,
                                                    r: 0,
                                                    bt: 'strfy',
                                                    why: 'ok',
                                                    prm: pPrm.slice(0, 8)
                                                });
                                            }
                                        }
                                    }
                                }
                            }
                        } catch (_se) {}
                        return origJsonStringify.apply(this, arguments);
                    };
                }
            } catch (_e) {}

            function stripContentLengthEarly(headers, alsoStripEncoding) {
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

            function isDeepJsonStripEnabled() {
                if (window.__tubeShieldState &&
                    window.__tubeShieldState.config &&
                    typeof window.__tubeShieldState.config.masterEnabled === 'boolean' &&
                    typeof window.__tubeShieldState.config.deepJsonStrip === 'boolean') {
                    return !!(window.__tubeShieldState.config.masterEnabled && window.__tubeShieldState.config.deepJsonStrip);
                }
                return window.__tubeShieldDeepJsonStrip !== false;
            }

            function extractUrlStringEarly(input) {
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

            function parseJsonWithXssiEarly(rawText, parseFn) {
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

            function stripMuteOnStartEarly(obj) {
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

            function stripAdFieldsEarly(obj, depth) {
                if (!obj || typeof obj !== 'object') return false;
                var d = depth || 0;
                if (d > 5) return false;
                var stripped = false;
                if (Array.isArray(obj)) {
                    var len = Math.min(obj.length, 16);
                    for (var a = 0; a < len; a++) {
                        if (obj[a] && typeof obj[a] === 'object' && stripAdFieldsEarly(obj[a], d + 1)) {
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
                if (stripMuteOnStartEarly(obj)) {
                    stripped = true;
                }
                if (obj.playerResponse && typeof obj.playerResponse === 'object' && obj.playerResponse !== obj) {
                    if (stripAdFieldsEarly(obj.playerResponse, d + 1)) {
                        stripped = true;
                    }
                }
                if (obj.response && typeof obj.response === 'object' && obj.response !== obj && obj.response.playerResponse) {
                    if (stripAdFieldsEarly(obj.response.playerResponse, d + 1)) {
                        stripped = true;
                    }
                }
                if (obj.args && typeof obj.args === 'object' && obj.args.raw_player_response && typeof obj.args.raw_player_response === 'object') {
                    if (stripAdFieldsEarly(obj.args.raw_player_response, d + 1)) {
                        stripped = true;
                    }
                }
                if (obj.endpoint && obj.endpoint.watchEndpoint && obj.endpoint.watchEndpoint.unserializedPrefetchData &&
                    obj.endpoint.watchEndpoint.unserializedPrefetchData.playerResponse) {
                    if (stripAdFieldsEarly(obj.endpoint.watchEndpoint.unserializedPrefetchData.playerResponse, d + 1)) {
                        stripped = true;
                    }
                }
                return stripped;
            }

            function shouldInspectPlayerUrlEarly(url) {
                if (!url || typeof url !== 'string') return false;
                if (url.indexOf('/ad_break') !== -1) return false;
                return url.indexOf('/youtubei/v1/player') !== -1 ||
                    url.indexOf('/youtubei/v1/get_watch') !== -1 ||
                    url.indexOf('/youtubei/v1/navigation/resolve_url') !== -1 ||
                    url.indexOf('/youtubei/v1/reel/reel_item_watch') !== -1 ||
                    url.indexOf('pbj=1') !== -1;
            }

            function shouldPatchNoAdOutboundUrlEarly(url) {
                if (!url || typeof url !== 'string') return false;
                if (url.indexOf('/ad_break') !== -1) return false;
                return url.indexOf('/youtubei/v1/get_watch') !== -1 ||
                    url.indexOf('/youtubei/v1/player') !== -1;
            }

            function extractPlayabilityStatusEarly(data) {
                if (!data || typeof data !== 'object') return '';
                if (Array.isArray(data)) {
                    for (var i = 0; i < data.length && i < 8; i++) {
                        var s = extractPlayabilityStatusEarly(data[i]);
                        if (s) return s;
                    }
                    return '';
                }
                var ps = data.playabilityStatus ||
                    (data.playerResponse && data.playerResponse.playabilityStatus) ||
                    (data.response && data.response.playerResponse && data.response.playerResponse.playabilityStatus);
                return (ps && typeof ps.status === 'string') ? ps.status : '';
            }

            function patchNoAdRequestBodyEarly(url, rawBody, parseFn) {
                var result = { body: rawBody, patched: false, videoId: '', clientName: '', reason: 'unknown', prm: '' };
                if (!rawBody || typeof rawBody !== 'string') {
                    result.reason = 'no_body';
                    return result;
                }
                if (!isDeepJsonStripEnabled()) {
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
                    var isGetWatch = url.indexOf('/youtubei/v1/get_watch') !== -1;
                    if (isGetWatch) {
                        var pr = payload.playerRequest;
                        if (!isMwebClientEarly(clientName)) {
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
                            result.body = origJsonStringify(payload);
                            result.patched = true;
                            result.reason = 'ok';
                        } else {
                            result.reason = 'already';
                        }
                    } else if (url.indexOf('/youtubei/v1/player') !== -1) {
                        if (!isWebOrMwebClientEarly(clientName)) {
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
                            result.body = origJsonStringify(payload);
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

            function textMightContainAdKeys(rawText) {
                if (!rawText || typeof rawText !== 'string') return false;
                return rawText.indexOf('"adPlacements"') !== -1 ||
                    rawText.indexOf('"playerAds"') !== -1 ||
                    rawText.indexOf('"adSlots"') !== -1 ||
                    rawText.indexOf('"adBreakUrl"') !== -1 ||
                    rawText.indexOf('"muteOnStart"') !== -1;
            }

            var preconnectedOrigins = {};
            var gvPreconnectCount = 0;

            function ensurePreconnect(origin, isGoogleVideo) {
                if (!origin || preconnectedOrigins[origin]) return;
                if (isGoogleVideo && gvPreconnectCount >= 2) return;
                try {
                    var parent = document.head || document.documentElement;
                    if (!parent || typeof document.createElement !== 'function') return;
                    preconnectedOrigins[origin] = true;
                    if (isGoogleVideo) gvPreconnectCount++;
                    var link = document.createElement('link');
                    link.rel = 'preconnect';
                    link.href = origin;
                    link.crossOrigin = 'anonymous';
                    parent.appendChild(link);
                } catch (_e) {}
            }

            function warmGoogleVideoPreconnect(data) {
                try {
                    if (!data || typeof data !== 'object' || gvPreconnectCount >= 2) return;
                    var pr = (data.streamingData ? data : (data.playerResponse || (data.response && data.response.playerResponse)));
                    if (!pr && Array.isArray(data)) {
                        for (var k = 0; k < data.length && k < 8; k++) {
                            if (data[k] && data[k].playerResponse && data[k].playerResponse.streamingData) {
                                pr = data[k].playerResponse;
                                break;
                            }
                        }
                    }
                    var sd = pr && pr.streamingData;
                    if (!sd) return;
                    var list = (Array.isArray(sd.adaptiveFormats) && sd.adaptiveFormats.length > 0)
                        ? sd.adaptiveFormats
                        : (Array.isArray(sd.formats) ? sd.formats : []);
                    for (var i = 0; i < list.length && i < 4; i++) {
                        var u = list[i] && list[i].url;
                        if (typeof u === 'string' && u.indexOf('https://') === 0) {
                            var slash = u.indexOf('/', 8);
                            if (slash > 8) {
                                var origin = u.slice(0, slash);
                                if (origin.indexOf('.googlevideo.com') !== -1) {
                                    ensurePreconnect(origin, true);
                                    break;
                                }
                            }
                        }
                    }
                } catch (_e) {}
            }

            ensurePreconnect('https://i.ytimg.com', false);
            ensurePreconnect('https://youtubei.googleapis.com', false);

            function runFormatCaptureAndWarm(data) {
                if (!data) return;
                warmGoogleVideoPreconnect(data);
                try {
                    if (typeof window.__tubeShieldCaptureFormats === 'function') {
                        window.__tubeShieldCaptureFormats(data);
                    }
                } catch (_e) {}
            }

            function notifyFormatCapture(data) {
                if (!data) return;
                setTimeout(function () {
                    runFormatCaptureAndWarm(data);
                }, 120);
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

            // ---- Preserve Home feed across Back navigation from videos ----
            var HOME_FEED_STORAGE_KEY = '__tsHomeFeedData';
            var HOME_ALLOW_FRESH_KEY = '__tsHomeAllowFresh';
            var HOME_FEED_MAX_AGE_MS = 30 * 60 * 1000;
            var HOME_FEED_MAX_CHARS = 2200000;
            var lastDocHref = window.location.href;

            function isExactHomeUrl(urlStr) {
                try {
                    var u = new URL(urlStr || window.location.href, window.location.href);
                    if (!/(^|\.)youtube\.com$/i.test(u.hostname)) return false;
                    var p = u.pathname || '/';
                    return (p === '/' || p === '') && !u.searchParams.get('search_query');
                } catch (_e) {
                    return false;
                }
            }

            function isVideoRouteUrl(urlStr) {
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

            function isBrowseEndpointUrl(url) {
                if (!url || typeof url !== 'string') return false;
                return url.indexOf('/youtubei/v1/browse') !== -1;
            }

            function isRootHomeBrowseBody(bodyStr) {
                if (!bodyStr || typeof bodyStr !== 'string') return false;
                if (bodyStr.indexOf('FEwhat_to_watch') === -1) return false;
                try {
                    var parsed = JSON.parse(bodyStr);
                    return !!(parsed &&
                        parsed.browseId === 'FEwhat_to_watch' &&
                        !parsed.continuation &&
                        !parsed.params);
                } catch (_e) {
                    return false;
                }
            }

            function readCachedHomeFeed() {
                var now = Date.now();
                if (window.__tubeShieldHomeFeedCache &&
                    typeof window.__tubeShieldHomeFeedCache.body === 'string' &&
                    window.__tubeShieldHomeFeedCache.body.length > 0 &&
                    (now - (window.__tubeShieldHomeFeedCache.ts || 0)) <= HOME_FEED_MAX_AGE_MS) {
                    return window.__tubeShieldHomeFeedCache.body;
                }
                try {
                    if (typeof sessionStorage === 'undefined') return null;
                    var raw = sessionStorage.getItem(HOME_FEED_STORAGE_KEY);
                    if (!raw) return null;
                    var parsed = JSON.parse(raw);
                    if (parsed &&
                        typeof parsed.body === 'string' &&
                        parsed.body.length > 0 &&
                        (now - (parsed.ts || 0)) <= HOME_FEED_MAX_AGE_MS) {
                        window.__tubeShieldHomeFeedCache = { body: parsed.body, ts: parsed.ts };
                        return parsed.body;
                    }
                } catch (_e) {}
                return null;
            }

            var homePersistTimer = null;
            function writeCachedHomeFeed(bodyStr) {
                if (!bodyStr || typeof bodyStr !== 'string' || bodyStr.length > HOME_FEED_MAX_CHARS) return;
                var entry = { body: bodyStr, ts: Date.now() };
                window.__tubeShieldHomeFeedCache = entry;
                try {
                    if (typeof sessionStorage !== 'undefined') {
                        sessionStorage.removeItem(HOME_ALLOW_FRESH_KEY);
                        if (homePersistTimer) clearTimeout(homePersistTimer);
                        homePersistTimer = setTimeout(function () {
                            homePersistTimer = null;
                            try {
                                sessionStorage.setItem(HOME_FEED_STORAGE_KEY, JSON.stringify(entry));
                            } catch (_e) {}
                        }, 100);
                    }
                } catch (_e) {}
            }

            window.__tubeShieldAllowFreshHome = function () {
                if (homePersistTimer) {
                    clearTimeout(homePersistTimer);
                    homePersistTimer = null;
                }
                window.__tubeShieldProtectHomeFeedUntil = 0;
                window.__tubeShieldHomeFeedCache = null;
                try {
                    if (typeof sessionStorage !== 'undefined') {
                        sessionStorage.removeItem(HOME_FEED_STORAGE_KEY);
                        sessionStorage.setItem(HOME_ALLOW_FRESH_KEY, '1');
                    }
                } catch (_e) {}
            };

            function isFreshHomeExplicitlyAllowed() {
                try {
                    return typeof sessionStorage !== 'undefined' &&
                        sessionStorage.getItem(HOME_ALLOW_FRESH_KEY) === '1';
                } catch (_e) {
                    return false;
                }
            }

            function shouldRestoreInitialHomeOnReload() {
                if (!isExactHomeUrl(window.location.href)) return false;
                if (isFreshHomeExplicitlyAllowed()) return false;
                try {
                    if (typeof performance !== 'undefined' && typeof performance.getEntriesByType === 'function') {
                        var navEntries = performance.getEntriesByType('navigation');
                        if (navEntries && navEntries[0] && navEntries[0].type === 'back_forward') {
                            return true;
                        }
                    }
                    if (document.referrer && isVideoRouteUrl(document.referrer)) {
                        return true;
                    }
                } catch (_e) {}
                return false;
            }

            // Track navigation transitions before YouTube's own popstate listener runs
            window.addEventListener('popstate', function () {
                var newHref = window.location.href;
                if (isVideoRouteUrl(lastDocHref) && isExactHomeUrl(newHref) && !isFreshHomeExplicitlyAllowed()) {
                    window.__tubeShieldProtectHomeFeedUntil = Date.now() + 4500;
                }
                lastDocHref = newHref;
            }, true);

            try {
                var origPushTrack = history.pushState;
                var origReplaceTrack = history.replaceState;
                history.pushState = function () {
                    var r = origPushTrack.apply(this, arguments);
                    lastDocHref = window.location.href;
                    return r;
                };
                history.replaceState = function () {
                    var r = origReplaceTrack.apply(this, arguments);
                    lastDocHref = window.location.href;
                    return r;
                };
            } catch (_e) {}

            // Cache/restore ytInitialData on exact Home route (protects against full-page back reloads)
            try {
                var initDataDesc = Object.getOwnPropertyDescriptor(window, 'ytInitialData');
                if (!initDataDesc || initDataDesc.configurable !== false) {
                    var initialDataVal = window.ytInitialData;
                    var applyInitialHomeCache = function (val) {
                        if (!isExactHomeUrl(window.location.href)) return val;
                        if (shouldRestoreInitialHomeOnReload()) {
                            var cachedStr = readCachedHomeFeed();
                            if (cachedStr) {
                                try {
                                    var cachedObj = JSON.parse(cachedStr);
                                    if (cachedObj && cachedObj.contents) {
                                        window.__tubeShieldProtectHomeFeedUntil = Date.now() + 4500;
                                        return cachedObj;
                                    }
                                } catch (_e) {}
                            }
                        }
                        if (val && typeof val === 'object' && val.contents) {
                            setTimeout(function () {
                                try {
                                    writeCachedHomeFeed(JSON.stringify(val));
                                } catch (_e) {}
                            }, 120);
                        }
                        return val;
                    };
                    if (initialDataVal && typeof initialDataVal === 'object') {
                        initialDataVal = applyInitialHomeCache(initialDataVal);
                    }
                    Object.defineProperty(window, 'ytInitialData', {
                        configurable: true,
                        enumerable: true,
                        get: function () {
                            return initialDataVal;
                        },
                        set: function (val) {
                            initialDataVal = (val && typeof val === 'object') ? applyInitialHomeCache(val) : val;
                        }
                    });
                }
            } catch (_e) {}

            var origJsonParse = JSON.parse;

            function processPlayerResponseEarly(response, rawText) {
                if (!rawText) return { response: response, data: null, stripped: false };
                if (!isDeepJsonStripEnabled() || !textMightContainAdKeys(rawText)) {
                    setTimeout(function () {
                        try {
                            var lazyParsed = parseJsonWithXssiEarly(rawText, origJsonParse);
                            runFormatCaptureAndWarm(lazyParsed.data);
                        } catch (_e) {}
                    }, 250);
                    return { response: response, data: null, stripped: false };
                }
                var parsedInfo = parseJsonWithXssiEarly(rawText, origJsonParse);
                var data = parsedInfo.data;
                notifyFormatCapture(data);
                if (stripAdFieldsEarly(data)) {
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

            // Hook window.fetch before YouTube caches a reference
            if (typeof window.fetch === 'function') {
                var origFetch = window.fetch;
                window.fetch = function () {
                    var self = this;
                    var origArgs = Array.prototype.slice.call(arguments);
                    var reqUrl = '';
                    var reqBodyStr = '';
                    var decodedBody = { str: '', bt: 'none' };
                    var isReqObj = false;
                    try {
                        isReqObj = (typeof Request !== 'undefined' && origArgs[0] instanceof Request);
                        reqUrl = extractUrlStringEarly(origArgs[0]);
                        if (origArgs[1] && origArgs[1].body !== undefined && origArgs[1].body !== null) {
                            decodedBody = decodeBodySyncEarly(origArgs[1].body);
                            reqBodyStr = decodedBody.str;
                        }
                    } catch (_e) {}

                    // Immediately bypass non-https requests (including YouTube's f.i_ data: URI Request bait)
                    if (reqUrl && reqUrl.indexOf('https://') !== 0 && reqUrl.indexOf('http://') !== 0 && reqUrl.indexOf('/') !== 0) {
                        return origFetch.apply(self, origArgs);
                    }

                    // Prevent Back-navigation auto-refresh of Home feed (FEwhat_to_watch, no continuation, no params)
                    var isRootHomeReq = isBrowseEndpointUrl(reqUrl) && isRootHomeBrowseBody(reqBodyStr);
                    if (isRootHomeReq) {
                        var nowMs = Date.now();
                        var protectedNow = nowMs < (window.__tubeShieldProtectHomeFeedUntil || 0);
                        if (protectedNow && !isFreshHomeExplicitlyAllowed()) {
                            var cachedHomeBody = readCachedHomeFeed();
                            if (cachedHomeBody) {
                                return Promise.resolve(new Response(cachedHomeBody, {
                                    status: 200,
                                    statusText: 'OK',
                                    headers: new Headers({ 'content-type': 'application/json; charset=UTF-8' })
                                }));
                            }
                        }
                        var browsePromise = origFetch.apply(self, origArgs);
                        return browsePromise.then(function (response) {
                            try {
                                if (response && response.ok) {
                                    var ct = (response.headers.get('content-type') || '').toLowerCase();
                                    if (ct.indexOf('application/json') !== -1) {
                                        response.clone().text().then(function (txt) {
                                            if (txt && txt.indexOf('contents') !== -1) {
                                                writeCachedHomeFeed(txt);
                                            }
                                        }).catch(function () {});
                                    }
                                }
                            } catch (_e) {}
                            return response;
                        });
                    }

                    var runFetchAndInspect = function (callArgs, patchedMeta, retryArgs) {
                        var promise = origFetch.apply(self, callArgs);
                        if (!shouldInspectPlayerUrlEarly(reqUrl)) {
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
                                    var hadAdKeys = textMightContainAdKeys(rawText);
                                    var status = '';
                                    // If no-ad outbound params ever cause ERROR/UNPLAYABLE, fall back once cleanly
                                    if (patchedMeta && patchedMeta.patched && retryArgs) {
                                        try {
                                            var checkInfo = parseJsonWithXssiEarly(rawText, origJsonParse);
                                            status = extractPlayabilityStatusEarly(checkInfo.data);
                                            if (status === 'ERROR' || status === 'UNPLAYABLE') {
                                                if (patchedMeta.videoId) {
                                                    noAdFallbackIds[patchedMeta.videoId] = true;
                                                }
                                                recordNetLogEarly({
                                                    t: Date.now(),
                                                    p: getNetPathEarly(reqUrl),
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
                                                            return processPlayerResponseEarly(retryResp, rTxt).response;
                                                        }).catch(function () { return retryResp; });
                                                    } catch (_re) {
                                                        return retryResp;
                                                    }
                                                });
                                            }
                                        } catch (_ce) {}
                                    }
                                    var processed = processPlayerResponseEarly(response, rawText);
                                    if (shouldPatchNoAdOutboundUrlEarly(reqUrl)) {
                                        if (!status && processed.data) {
                                            status = extractPlayabilityStatusEarly(processed.data);
                                        }
                                        var logEntry = {
                                            t: Date.now(),
                                            p: getNetPathEarly(reqUrl),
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
                                        recordNetLogEarly(logEntry);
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

                    if (shouldPatchNoAdOutboundUrlEarly(reqUrl)) {
                        if (reqBodyStr) {
                            var patchInfo = patchNoAdRequestBodyEarly(reqUrl, reqBodyStr, origJsonParse);
                            patchInfo.bt = decodedBody.bt;
                            if (patchInfo.patched) {
                                var patchedInit = Object.assign({}, origArgs[1], { body: patchInfo.body });
                                if (patchedInit.headers) patchedInit.headers = stripContentLengthEarly(patchedInit.headers, true);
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
                                return decodeBytesMaybeCompressedEarly(ab, bEnc);
                            }).then(function (dec) {
                                if (!dec.ok) {
                                    return runFetchAndInspect(origArgs, { clientName: '', patched: false, reason: 'dec_err', bt: 'blob', enc: dec.enc, ct: bCt, len: dec.len, hex: dec.hex, err: dec.err || '', prm: '' }, null);
                                }
                                var bPatch = patchNoAdRequestBodyEarly(reqUrl, dec.str, origJsonParse);
                                bPatch.bt = 'blob';
                                bPatch.enc = dec.enc;
                                if (bPatch.reason === 'parse_err') {
                                    bPatch.ct = bCt; bPatch.len = dec.len; bPatch.hex = dec.hex;
                                }
                                if (bPatch.patched) {
                                    var bInit = Object.assign({}, origArgs[1], { body: bPatch.body });
                                    if (bInit.headers) bInit.headers = stripContentLengthEarly(bInit.headers, true);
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
                                        return decodeBytesMaybeCompressedEarly(ab, rEnc);
                                    }).then(function (dec) {
                                        if (!dec.ok) {
                                            return runFetchAndInspect(origArgs, { clientName: '', patched: false, reason: 'dec_err', bt: reqBt, enc: dec.enc, ct: rCt, len: dec.len, hex: dec.hex, err: dec.err || '', prm: '' }, null);
                                        }
                                        var trimmed = dec.str ? dec.str.trim() : '';
                                        if (!trimmed || (trimmed.charAt(0) !== '{' && trimmed.charAt(0) !== '[')) {
                                            return runFetchAndInspect(origArgs, { clientName: '', patched: false, reason: 'non_json', bt: reqBt, enc: dec.enc, ct: rCt, len: dec.len, hex: dec.hex, prm: '' }, null);
                                        }
                                        var reqPatch = patchNoAdRequestBodyEarly(reqUrl, trimmed, origJsonParse);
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

            // Hook XMLHttpRequest before YouTube caches prototypes/descriptors
            try {
                var origOpen = XMLHttpRequest.prototype.open;
                var origSend = XMLHttpRequest.prototype.send;
                var origResponseText = Object.getOwnPropertyDescriptor(XMLHttpRequest.prototype, 'responseText');
                var origResponse = Object.getOwnPropertyDescriptor(XMLHttpRequest.prototype, 'response');

                function stripXhrTextEarly(xhr, raw) {
                    if (xhr.__tsRawLen === raw.length &&
                        xhr.__tsCachedUrl === xhr.__tsUrl &&
                        typeof xhr.__tsCachedText === 'string') {
                        return xhr.__tsCachedText;
                    }
                    if (!isDeepJsonStripEnabled() || !textMightContainAdKeys(raw)) {
                        xhr.__tsRawLen = raw.length;
                        xhr.__tsCachedUrl = xhr.__tsUrl;
                        xhr.__tsCachedText = raw;
                        setTimeout(function () {
                            try {
                                var lazyParsed = parseJsonWithXssiEarly(raw, origJsonParse);
                                runFormatCaptureAndWarm(lazyParsed.data);
                            } catch (_e) {}
                        }, 250);
                        return raw;
                    }
                    try {
                        var parsedInfo = parseJsonWithXssiEarly(raw, origJsonParse);
                        var parsed = parsedInfo.data;
                        notifyFormatCapture(parsed);
                        var outText = raw;
                        if (stripAdFieldsEarly(parsed)) {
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
                    this.__tsUrl = extractUrlStringEarly(url);
                    this.__tsRawLen = -1;
                    this.__tsCachedUrl = '';
                    this.__tsCachedText = null;
                    return origOpen.apply(this, arguments);
                };

                XMLHttpRequest.prototype.send = function (body) {
                    if (shouldPatchNoAdOutboundUrlEarly(this.__tsUrl)) {
                        var dec = decodeBodySyncEarly(body);
                        var patchInfo = dec.str
                            ? patchNoAdRequestBodyEarly(this.__tsUrl, dec.str, origJsonParse)
                            : { body: body, patched: false, clientName: '', reason: 'no_str_body', prm: '' };
                        recordNetLogEarly({
                            t: Date.now(),
                            p: getNetPathEarly(this.__tsUrl),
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
                                shouldInspectPlayerUrlEarly(this.__tsUrl) &&
                                typeof raw === 'string' &&
                                raw.length > 0) {
                                return stripXhrTextEarly(this, raw);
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
                            if (this.readyState === 4 && shouldInspectPlayerUrlEarly(this.__tsUrl)) {
                                if (raw && typeof raw === 'object') {
                                    notifyFormatCapture(raw);
                                    if (isDeepJsonStripEnabled()) {
                                        stripAdFieldsEarly(raw);
                                    }
                                } else if (typeof raw === 'string' && raw.length > 0) {
                                    return stripXhrTextEarly(this, raw);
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
