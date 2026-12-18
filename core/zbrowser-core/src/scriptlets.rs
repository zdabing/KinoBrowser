use adblock::resources::{PermissionMask, Resource, ResourceType};

const B64_TABLE: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";

pub(crate) fn base64_encode(input: &[u8]) -> String {
    if input.is_empty() {
        return String::new();
    }
    let mut out = String::with_capacity(input.len().div_ceil(3) * 4);
    for chunk in input.chunks(3) {
        let b0 = chunk[0] as usize;
        out.push(B64_TABLE[b0 >> 2] as char);
        match chunk.len() {
            1 => {
                out.push(B64_TABLE[(b0 & 0x03) << 4] as char);
                out.push('=');
                out.push('=');
            }
            2 => {
                let b1 = chunk[1] as usize;
                out.push(B64_TABLE[((b0 & 0x03) << 4) | (b1 >> 4)] as char);
                out.push(B64_TABLE[(b1 & 0x0f) << 2] as char);
                out.push('=');
            }
            _ => {
                let b1 = chunk[1] as usize;
                let b2 = chunk[2] as usize;
                out.push(B64_TABLE[((b0 & 0x03) << 4) | (b1 >> 4)] as char);
                out.push(B64_TABLE[((b1 & 0x0f) << 2) | (b2 >> 6)] as char);
                out.push(B64_TABLE[b2 & 0x3f] as char);
            }
        }
    }
    out
}

fn tpl(name: &str, aliases: &[&str], js_body: &str) -> Resource {
    Resource {
        name: name.to_string(),
        aliases: aliases.iter().map(|s| (*s).to_string()).collect(),
        kind: ResourceType::Template,
        content: base64_encode(js_body.as_bytes()),
        dependencies: Vec::new(),
        permission: PermissionMask::default(),
    }
}

// Every template body MUST start with `function <name>(` (no leading whitespace)
// so `adblock-rust` matches its function-style scriptlet pattern.
const JS_SET_CONSTANT: &str = r###"function __zb_sl_set_constant(propPath, rawVal) {
  try {
    if (!propPath) return;
    var val;
    if (rawVal === 'true') val = true;
    else if (rawVal === 'false') val = false;
    else if (rawVal === 'undefined') val = undefined;
    else if (rawVal === 'null') val = null;
    else if (rawVal === 'noopFunc') val = function() {};
    else if (rawVal === 'trueFunc') val = function() { return true; };
    else if (rawVal === 'falseFunc') val = function() { return false; };
    else if (rawVal === 'noopArray' || rawVal === 'emptyArr') val = [];
    else if (rawVal === 'noopObject' || rawVal === 'emptyObj') val = {};
    else if (rawVal === 'emptyStr' || rawVal === "''") val = '';
    else if (rawVal === 'yes') val = 'yes';
    else if (rawVal === 'no') val = 'no';
    else if (/^-?\d+(\.\d+)?$/.test(rawVal)) {
      var n = parseFloat(rawVal);
      if (isFinite(n)) val = n;
      else return;
    } else {
      return;
    }
    var parts = String(propPath).split('.');
    var prop = parts.pop();
    if (!prop) return;
    var owner = window;
    for (var i = 0; i < parts.length; i++) {
      var k = parts[i];
      if (!k) return;
      if (owner[k] === undefined || owner[k] === null || typeof owner[k] !== 'object') {
        owner[k] = {};
      }
      owner = owner[k];
    }
    var desc = Object.getOwnPropertyDescriptor(owner, prop);
    if (desc && !desc.configurable) {
      if (desc.writable) { owner[prop] = val; }
      return;
    }
    Object.defineProperty(owner, prop, {
      configurable: true,
      enumerable: true,
      get: function() { return val; },
      set: function() {}
    });
  } catch (_) {}
}"###;

const JS_ABORT_ON_PROPERTY_READ: &str = r###"function __zb_sl_aopr(propPath) {
  try {
    if (!propPath) return;
    var magic = '__zbAbort_' + Math.random().toString(36).slice(2, 9);
    if (!window.__zbAbortOnErrPatched) {
      window.__zbAbortOnErrPatched = true;
      window.__zbAbortMagicSet = {};
      var prevOnErr = window.onerror;
      window.onerror = function(msg) {
        if (typeof msg === 'string') {
          var keys = Object.keys(window.__zbAbortMagicSet || {});
          for (var i = 0; i < keys.length; i++) {
            if (msg.indexOf(keys[i]) !== -1) return true;
          }
        }
        if (typeof prevOnErr === 'function') return prevOnErr.apply(this, arguments);
        return false;
      };
    }
    window.__zbAbortMagicSet[magic] = true;
    var parts = String(propPath).split('.');
    var prop = parts.pop();
    if (!prop) return;
    var owner = window;
    for (var i = 0; i < parts.length; i++) {
      var k = parts[i];
      if (!k) return;
      if (owner[k] === undefined || owner[k] === null) { owner[k] = {}; }
      owner = owner[k];
    }
    var desc = Object.getOwnPropertyDescriptor(owner, prop);
    if (desc && !desc.configurable) return;
    Object.defineProperty(owner, prop, {
      configurable: true,
      get: function() { throw new ReferenceError(magic); },
      set: function() {}
    });
  } catch (_) {}
}"###;

const JS_ABORT_ON_PROPERTY_WRITE: &str = r###"function __zb_sl_aopw(propPath) {
  try {
    if (!propPath) return;
    var magic = '__zbAbortW_' + Math.random().toString(36).slice(2, 9);
    if (!window.__zbAbortOnErrPatched) {
      window.__zbAbortOnErrPatched = true;
      window.__zbAbortMagicSet = {};
      var prevOnErr = window.onerror;
      window.onerror = function(msg) {
        if (typeof msg === 'string') {
          var keys = Object.keys(window.__zbAbortMagicSet || {});
          for (var i = 0; i < keys.length; i++) {
            if (msg.indexOf(keys[i]) !== -1) return true;
          }
        }
        if (typeof prevOnErr === 'function') return prevOnErr.apply(this, arguments);
        return false;
      };
    }
    window.__zbAbortMagicSet[magic] = true;
    var parts = String(propPath).split('.');
    var prop = parts.pop();
    if (!prop) return;
    var owner = window;
    for (var i = 0; i < parts.length; i++) {
      var k = parts[i];
      if (!k) return;
      if (owner[k] === undefined || owner[k] === null) { owner[k] = {}; }
      owner = owner[k];
    }
    var desc = Object.getOwnPropertyDescriptor(owner, prop);
    if (desc && !desc.configurable) return;
    var stored = owner[prop];
    Object.defineProperty(owner, prop, {
      configurable: true,
      get: function() { return stored; },
      set: function() { throw new ReferenceError(magic); }
    });
  } catch (_) {}
}"###;

const JS_ABORT_CURRENT_INLINE_SCRIPT: &str = r###"function __zb_sl_acis(propPath, needle) {
  try {
    if (!propPath) return;
    var parseMatcher = function(raw) {
      if (!raw) return function() { return true; };
      var s = String(raw);
      var neg = false;
      if (s.charAt(0) === '!') { neg = true; s = s.slice(1); }
      var re = null;
      if (s.length >= 2 && s.charAt(0) === '/') {
        var last = s.lastIndexOf('/');
        if (last > 0) {
          try { re = new RegExp(s.slice(1, last), s.slice(last + 1)); } catch (_) {}
        }
      }
      return function(txt) {
        var matched = re ? re.test(txt) : txt.indexOf(s) !== -1;
        return neg ? !matched : matched;
      };
    };
    var matchFn = parseMatcher(needle || '');
    var magic = '__zbAcis_' + Math.random().toString(36).slice(2, 9);
    if (!window.__zbAbortOnErrPatched) {
      window.__zbAbortOnErrPatched = true;
      window.__zbAbortMagicSet = {};
      var prevOnErr = window.onerror;
      window.onerror = function(msg) {
        if (typeof msg === 'string') {
          var keys = Object.keys(window.__zbAbortMagicSet || {});
          for (var i = 0; i < keys.length; i++) {
            if (msg.indexOf(keys[i]) !== -1) return true;
          }
        }
        if (typeof prevOnErr === 'function') return prevOnErr.apply(this, arguments);
        return false;
      };
    }
    window.__zbAbortMagicSet[magic] = true;
    var parts = String(propPath).split('.');
    var prop = parts.pop();
    if (!prop) return;
    var owner = window;
    for (var i = 0; i < parts.length; i++) {
      var k = parts[i];
      if (!k) return;
      if (owner[k] === undefined || owner[k] === null) { owner[k] = {}; }
      owner = owner[k];
    }
    var desc = Object.getOwnPropertyDescriptor(owner, prop);
    if (desc && !desc.configurable) return;
    var origVal = owner[prop];
    var origGet = desc && desc.get;
    var origSet = desc && desc.set;
    Object.defineProperty(owner, prop, {
      configurable: true,
      get: function() {
        try {
          var cs = document.currentScript;
          if (cs && cs instanceof HTMLScriptElement && cs.src === '' && matchFn(cs.textContent || '')) {
            throw new ReferenceError(magic);
          }
        } catch (err) {
          if (err && String(err.message).indexOf(magic) !== -1) throw err;
        }
        return origGet ? origGet.call(this) : origVal;
      },
      set: function(v) {
        if (origSet) origSet.call(this, v);
        else origVal = v;
      }
    });
  } catch (_) {}
}"###;

const JS_NO_SETTIMEOUT_IF: &str = r###"function __zb_sl_nostif(needle, delayArg) {
  try {
    var s = needle === undefined || needle === null ? '' : String(needle);
    var neg = false;
    if (s.charAt(0) === '!') { neg = true; s = s.slice(1); }
    var re = null;
    if (s.length >= 2 && s.charAt(0) === '/') {
      var last = s.lastIndexOf('/');
      if (last > 0) {
        try { re = new RegExp(s.slice(1, last), s.slice(last + 1)); } catch (_) {}
      }
    }
    var delaySpec = delayArg === undefined || delayArg === null ? '' : String(delayArg).trim();
    var delayNeg = false;
    var targetDelay = NaN;
    if (delaySpec !== '' && delaySpec !== '*') {
      if (delaySpec.charAt(0) === '!') {
        delayNeg = true;
        delaySpec = delaySpec.slice(1);
      }
      targetDelay = parseInt(delaySpec, 10);
    }
    var orig = window.setTimeout;
    if (typeof orig !== 'function') return;
    window.setTimeout = function(cb, delay) {
      try {
        var txt = typeof cb === 'function' ? Function.prototype.toString.call(cb) : String(cb || '');
        var textMatch = s === '' ? true : (re ? re.test(txt) : txt.indexOf(s) !== -1);
        if (neg) textMatch = !textMatch;
        var dNum = parseInt(delay, 10) || 0;
        var delayMatch = isNaN(targetDelay) ? true : (delayNeg ? dNum !== targetDelay : dNum === targetDelay);
        if (textMatch && delayMatch) return 0;
      } catch (_) {}
      return orig.apply(this, arguments);
    };
  } catch (_) {}
}"###;

const JS_NO_SETINTERVAL_IF: &str = r###"function __zb_sl_nosiif(needle, delayArg) {
  try {
    var s = needle === undefined || needle === null ? '' : String(needle);
    var neg = false;
    if (s.charAt(0) === '!') { neg = true; s = s.slice(1); }
    var re = null;
    if (s.length >= 2 && s.charAt(0) === '/') {
      var last = s.lastIndexOf('/');
      if (last > 0) {
        try { re = new RegExp(s.slice(1, last), s.slice(last + 1)); } catch (_) {}
      }
    }
    var delaySpec = delayArg === undefined || delayArg === null ? '' : String(delayArg).trim();
    var delayNeg = false;
    var targetDelay = NaN;
    if (delaySpec !== '' && delaySpec !== '*') {
      if (delaySpec.charAt(0) === '!') {
        delayNeg = true;
        delaySpec = delaySpec.slice(1);
      }
      targetDelay = parseInt(delaySpec, 10);
    }
    var orig = window.setInterval;
    if (typeof orig !== 'function') return;
    window.setInterval = function(cb, delay) {
      try {
        var txt = typeof cb === 'function' ? Function.prototype.toString.call(cb) : String(cb || '');
        var textMatch = s === '' ? true : (re ? re.test(txt) : txt.indexOf(s) !== -1);
        if (neg) textMatch = !textMatch;
        var dNum = parseInt(delay, 10) || 0;
        var delayMatch = isNaN(targetDelay) ? true : (delayNeg ? dNum !== targetDelay : dNum === targetDelay);
        if (textMatch && delayMatch) return 0;
      } catch (_) {}
      return orig.apply(this, arguments);
    };
  } catch (_) {}
}"###;

const JS_PREVENT_ADD_EVENT_LISTENER: &str = r###"function __zb_sl_aeld(typeArg, listenerArg) {
  try {
    var compile = function(raw) {
      if (raw === undefined || raw === null || raw === '') return function() { return true; };
      var s = String(raw);
      var neg = false;
      if (s.charAt(0) === '!') { neg = true; s = s.slice(1); }
      var re = null;
      if (s.length >= 2 && s.charAt(0) === '/') {
        var last = s.lastIndexOf('/');
        if (last > 0) {
          try { re = new RegExp(s.slice(1, last), s.slice(last + 1)); } catch (_) {}
        }
      }
      return function(val) {
        var m = re ? re.test(val) : val.indexOf(s) !== -1;
        return neg ? !m : m;
      };
    };
    var matchType = compile(typeArg);
    var matchListener = compile(listenerArg);
    var proto = typeof EventTarget !== 'undefined' ? EventTarget.prototype : null;
    if (!proto || typeof proto.addEventListener !== 'function') return;
    var orig = proto.addEventListener;
    proto.addEventListener = function(type, listener) {
      try {
        var tStr = String(type || '');
        var lStr = typeof listener === 'function'
          ? Function.prototype.toString.call(listener)
          : (listener && typeof listener.handleEvent === 'function' ? Function.prototype.toString.call(listener.handleEvent) : '');
        if (matchType(tStr) && matchListener(lStr)) return;
      } catch (_) {}
      return orig.apply(this, arguments);
    };
  } catch (_) {}
}"###;

const JS_NO_WINDOW_OPEN_IF: &str = r###"function __zb_sl_nowoif(needle) {
  try {
    var s = needle === undefined || needle === null ? '' : String(needle);
    var neg = false;
    if (s.charAt(0) === '!') { neg = true; s = s.slice(1); }
    var re = null;
    if (s.length >= 2 && s.charAt(0) === '/') {
      var last = s.lastIndexOf('/');
      if (last > 0) {
        try { re = new RegExp(s.slice(1, last), s.slice(last + 1)); } catch (_) {}
      }
    }
    var orig = window.open;
    if (typeof orig !== 'function') return;
    window.open = function(url) {
      try {
        var u = String(url || '');
        var matched = s === '' ? true : (re ? re.test(u) : u.indexOf(s) !== -1);
        if (neg) matched = !matched;
        if (matched) {
          return { closed: false, focus: function(){}, blur: function(){}, close: function(){}, location: { href: u } };
        }
      } catch (_) {}
      return orig.apply(this, arguments);
    };
  } catch (_) {}
}"###;

const JS_NO_FETCH_IF: &str = r###"function __zb_sl_no_fetch_if(propsArg) {
  try {
    if (typeof window.fetch !== 'function') return;
    var s = propsArg === undefined || propsArg === null ? '' : String(propsArg);
    if (s.indexOf('url:') === 0) s = s.slice(4);
    var neg = false;
    if (s.charAt(0) === '!') { neg = true; s = s.slice(1); }
    var re = null;
    if (s.length >= 2 && s.charAt(0) === '/') {
      var last = s.lastIndexOf('/');
      if (last > 0) {
        try { re = new RegExp(s.slice(1, last), s.slice(last + 1)); } catch (_) {}
      }
    }
    var origFetch = window.fetch;
    window.fetch = function(input) {
      try {
        var urlStr = typeof input === 'string' ? input : (input && input.url ? String(input.url) : String(input || ''));
        var matched = s === '' ? true : (re ? re.test(urlStr) : urlStr.indexOf(s) !== -1);
        if (neg) matched = !matched;
        if (matched && typeof Response === 'function') {
          return Promise.resolve(new Response('', { status: 200, statusText: 'OK' }));
        }
      } catch (_) {}
      return origFetch.apply(this, arguments);
    };
  } catch (_) {}
}"###;

const JS_NO_XHR_IF: &str = r###"function __zb_sl_no_xhr_if(propsArg) {
  try {
    if (typeof XMLHttpRequest !== 'function') return;
    var s = propsArg === undefined || propsArg === null ? '' : String(propsArg);
    if (s.indexOf('url:') === 0) s = s.slice(4);
    var neg = false;
    if (s.charAt(0) === '!') { neg = true; s = s.slice(1); }
    var re = null;
    if (s.length >= 2 && s.charAt(0) === '/') {
      var last = s.lastIndexOf('/');
      if (last > 0) {
        try { re = new RegExp(s.slice(1, last), s.slice(last + 1)); } catch (_) {}
      }
    }
    var proto = XMLHttpRequest.prototype;
    var origOpen = proto.open;
    var origSend = proto.send;
    proto.open = function(method, url) {
      try {
        var u = String(url || '');
        var m = s === '' ? true : (re ? re.test(u) : u.indexOf(s) !== -1);
        if (neg) m = !m;
        this.__zbBlockedUrl = m ? u : null;
      } catch (_) {}
      return origOpen.apply(this, arguments);
    };
    proto.send = function() {
      if (this.__zbBlockedUrl) {
        try {
          Object.defineProperty(this, 'readyState', { configurable: true, get: function() { return 4; } });
          Object.defineProperty(this, 'status', { configurable: true, get: function() { return 200; } });
          Object.defineProperty(this, 'responseText', { configurable: true, get: function() { return ''; } });
          Object.defineProperty(this, 'response', { configurable: true, get: function() { return ''; } });
          Object.defineProperty(this, 'responseURL', { configurable: true, get: function() { return this.__zbBlockedUrl; } });
          var self = this;
          setTimeout(function() {
            try {
              if (typeof self.onreadystatechange === 'function') self.onreadystatechange();
              if (typeof self.onload === 'function') self.onload();
              if (typeof Event === 'function' && typeof self.dispatchEvent === 'function') {
                self.dispatchEvent(new Event('readystatechange'));
                self.dispatchEvent(new Event('load'));
                self.dispatchEvent(new Event('loadend'));
              }
            } catch (_) {}
          }, 0);
        } catch (_) {}
        return;
      }
      return origSend.apply(this, arguments);
    };
  } catch (_) {}
}"###;

const JS_JSON_PRUNE: &str = r###"function __zb_sl_json_prune(rawPrunePaths, rawRequiredPaths) {
  try {
    if (!rawPrunePaths) return;
    var prunePaths = String(rawPrunePaths).trim().split(/\s+/).filter(Boolean);
    var reqPaths = rawRequiredPaths ? String(rawRequiredPaths).trim().split(/\s+/).filter(Boolean) : [];
    var hasPath = function(obj, parts, idx) {
      if (!obj || typeof obj !== 'object') return false;
      if (idx >= parts.length) return true;
      var k = parts[idx];
      if (k === '*') {
        var keys = Object.keys(obj);
        for (var i = 0; i < keys.length; i++) {
          if (idx === parts.length - 1 || hasPath(obj[keys[i]], parts, idx + 1)) return true;
        }
        return false;
      }
      if (!Object.prototype.hasOwnProperty.call(obj, k)) return false;
      if (idx === parts.length - 1) return true;
      return hasPath(obj[k], parts, idx + 1);
    };
    var delPath = function(obj, parts, idx) {
      if (!obj || typeof obj !== 'object' || idx >= parts.length) return;
      var k = parts[idx];
      if (k === '*') {
        var keys = Object.keys(obj);
        for (var i = 0; i < keys.length; i++) {
          if (idx === parts.length - 1) delete obj[keys[i]];
          else delPath(obj[keys[i]], parts, idx + 1);
        }
        return;
      }
      if (!Object.prototype.hasOwnProperty.call(obj, k)) return;
      if (idx === parts.length - 1) { delete obj[k]; return; }
      delPath(obj[k], parts, idx + 1);
    };
    var origParse = JSON.parse;
    JSON.parse = function() {
      var res = origParse.apply(this, arguments);
      try {
        if (res && typeof res === 'object') {
          var ok = true;
          for (var r = 0; r < reqPaths.length; r++) {
            if (!hasPath(res, reqPaths[r].split('.'), 0)) { ok = false; break; }
          }
          if (ok) {
            for (var p = 0; p < prunePaths.length; p++) {
              delPath(res, prunePaths[p].split('.'), 0);
            }
          }
        }
      } catch (_) {}
      return res;
    };
  } catch (_) {}
}"###;

const JS_REMOVE_ATTR: &str = r###"function __zb_sl_ra(attrsArg, selectorArg) {
  try {
    if (!attrsArg) return;
    var attrs = String(attrsArg).split(/\s*\|\s*|\s+/).filter(Boolean);
    var sel = selectorArg ? String(selectorArg) : '[' + attrs.join('],[') + ']';
    var sweep = function() {
      try {
        var els = document.querySelectorAll(sel);
        for (var i = 0; i < els.length; i++) {
          for (var j = 0; j < attrs.length; j++) {
            els[i].removeAttribute(attrs[j]);
          }
        }
      } catch (_) {}
    };
    var obsStarted = false;
    var startObs = function() {
      if (obsStarted || typeof MutationObserver !== 'function' || !document.documentElement) return;
      obsStarted = true;
      var t = null;
      new MutationObserver(function() {
        if (t) return;
        t = setTimeout(function() { t = null; sweep(); }, 100);
      }).observe(document.documentElement, { childList: true, subtree: true, attributes: true });
    };
    sweep();
    startObs();
    if (document.readyState === 'loading') {
      document.addEventListener('DOMContentLoaded', function() { sweep(); startObs(); }, { once: true });
    }
  } catch (_) {}
}"###;

const JS_REMOVE_CLASS: &str = r###"function __zb_sl_rc(classesArg, selectorArg) {
  try {
    if (!classesArg) return;
    var classes = String(classesArg).split(/\s*\|\s*|\s+/).filter(Boolean);
    var sel = selectorArg ? String(selectorArg) : '.' + classes.join(',.');
    var sweep = function() {
      try {
        var els = document.querySelectorAll(sel);
        for (var i = 0; i < els.length; i++) {
          for (var j = 0; j < classes.length; j++) {
            if (els[i].classList) els[i].classList.remove(classes[j]);
          }
        }
      } catch (_) {}
    };
    var obsStarted = false;
    var startObs = function() {
      if (obsStarted || typeof MutationObserver !== 'function' || !document.documentElement) return;
      obsStarted = true;
      var t = null;
      new MutationObserver(function() {
        if (t) return;
        t = setTimeout(function() { t = null; sweep(); }, 100);
      }).observe(document.documentElement, { childList: true, subtree: true, attributes: true });
    };
    sweep();
    startObs();
    if (document.readyState === 'loading') {
      document.addEventListener('DOMContentLoaded', function() { sweep(); startObs(); }, { once: true });
    }
  } catch (_) {}
}"###;

const JS_NOEVAL_IF: &str = r###"function __zb_sl_noeval_if(needle) {
  try {
    var s = needle === undefined || needle === null ? '' : String(needle);
    var neg = false;
    if (s.charAt(0) === '!') { neg = true; s = s.slice(1); }
    var re = null;
    if (s.length >= 2 && s.charAt(0) === '/') {
      var last = s.lastIndexOf('/');
      if (last > 0) {
        try { re = new RegExp(s.slice(1, last), s.slice(last + 1)); } catch (_) {}
      }
    }
    var origEval = window.eval;
    if (typeof origEval !== 'function') return;
    window.eval = function(code) {
      try {
        var txt = String(code || '');
        var m = s === '' ? true : (re ? re.test(txt) : txt.indexOf(s) !== -1);
        if (neg) m = !m;
        if (m) return undefined;
      } catch (_) {}
      return origEval.apply(this, arguments);
    };
  } catch (_) {}
}"###;

const JS_REMOVE_NODE_TEXT: &str = r###"function __zb_sl_rmnt(nodeNameArg, textArg) {
  try {
    if (!nodeNameArg) return;
    var targetTag = String(nodeNameArg).replace(/^#/, '').toUpperCase();
    var s = textArg === undefined || textArg === null ? '' : String(textArg);
    var neg = false;
    if (s.charAt(0) === '!') { neg = true; s = s.slice(1); }
    var re = null;
    if (s.length >= 2 && s.charAt(0) === '/') {
      var last = s.lastIndexOf('/');
      if (last > 0) {
        try { re = new RegExp(s.slice(1, last), s.slice(last + 1)); } catch (_) {}
      }
    }
    var sweep = function() {
      try {
        var els = document.getElementsByTagName(targetTag);
        for (var i = els.length - 1; i >= 0; i--) {
          var el = els[i];
          var txt = el.textContent || '';
          var m = s === '' ? true : (re ? re.test(txt) : txt.indexOf(s) !== -1);
          if (neg) m = !m;
          if (m && el.parentNode) el.parentNode.removeChild(el);
        }
      } catch (_) {}
    };
    var obsStarted = false;
    var startObs = function() {
      if (obsStarted || typeof MutationObserver !== 'function' || !document.documentElement) return;
      obsStarted = true;
      var t = null;
      new MutationObserver(function() {
        if (t) return;
        t = setTimeout(function() { t = null; sweep(); }, 100);
      }).observe(document.documentElement, { childList: true, subtree: true });
    };
    sweep();
    startObs();
    if (document.readyState === 'loading') {
      document.addEventListener('DOMContentLoaded', function() { sweep(); startObs(); }, { once: true });
    }
  } catch (_) {}
}"###;

pub fn builtin_scriptlet_resources() -> Vec<Resource> {
    vec![
        tpl(
            "set-constant.js",
            &[
                "set.js",
                "ubo-set-constant.js",
                "ubo-set.js",
                "set-constant-scriptlet.js",
            ],
            JS_SET_CONSTANT,
        ),
        tpl(
            "abort-on-property-read.js",
            &["aopr.js", "ubo-abort-on-property-read.js", "ubo-aopr.js"],
            JS_ABORT_ON_PROPERTY_READ,
        ),
        tpl(
            "abort-on-property-write.js",
            &["aopw.js", "ubo-abort-on-property-write.js", "ubo-aopw.js"],
            JS_ABORT_ON_PROPERTY_WRITE,
        ),
        tpl(
            "abort-current-inline-script.js",
            &[
                "acis.js",
                "abort-current-script.js",
                "ubo-abort-current-inline-script.js",
                "ubo-acis.js",
            ],
            JS_ABORT_CURRENT_INLINE_SCRIPT,
        ),
        tpl(
            "no-setTimeout-if.js",
            &[
                "no-settimeout-if.js",
                "nostif.js",
                "setTimeout-defuser.js",
                "ubo-no-setTimeout-if.js",
                "ubo-nostif.js",
            ],
            JS_NO_SETTIMEOUT_IF,
        ),
        tpl(
            "no-setInterval-if.js",
            &[
                "no-setinterval-if.js",
                "nosiif.js",
                "setInterval-defuser.js",
                "ubo-no-setInterval-if.js",
                "ubo-nosiif.js",
            ],
            JS_NO_SETINTERVAL_IF,
        ),
        tpl(
            "prevent-addEventListener.js",
            &[
                "aeld.js",
                "addEventListener-defuser.js",
                "no-addEventListener-if.js",
                "no-addeventlistener-if.js",
                "ubo-aeld.js",
            ],
            JS_PREVENT_ADD_EVENT_LISTENER,
        ),
        tpl(
            "no-window-open-if.js",
            &["nowoif.js", "window.open-defuser.js", "ubo-nowoif.js"],
            JS_NO_WINDOW_OPEN_IF,
        ),
        tpl("no-fetch-if.js", &["ubo-no-fetch-if.js"], JS_NO_FETCH_IF),
        tpl("no-xhr-if.js", &["ubo-no-xhr-if.js"], JS_NO_XHR_IF),
        tpl("json-prune.js", &["ubo-json-prune.js"], JS_JSON_PRUNE),
        tpl(
            "remove-attr.js",
            &["ra.js", "ubo-remove-attr.js", "ubo-ra.js"],
            JS_REMOVE_ATTR,
        ),
        tpl(
            "remove-class.js",
            &["rc.js", "ubo-remove-class.js", "ubo-rc.js"],
            JS_REMOVE_CLASS,
        ),
        tpl("noeval-if.js", &["ubo-noeval-if.js"], JS_NOEVAL_IF),
        tpl(
            "remove-node-text.js",
            &["rmnt.js", "ubo-rmnt.js"],
            JS_REMOVE_NODE_TEXT,
        ),
    ]
}

#[cfg(test)]
mod tests {
    use super::*;
    use adblock::lists::{FilterSet, ParseOptions};
    use adblock::resources::InMemoryResourceStorage;
    use adblock::Engine;
    use std::collections::HashSet;

    #[test]
    fn base64_encode_matches_rfc4648_vectors() {
        assert_eq!(base64_encode(b""), "");
        assert_eq!(base64_encode(b"f"), "Zg==");
        assert_eq!(base64_encode(b"fo"), "Zm8=");
        assert_eq!(base64_encode(b"foo"), "Zm9v");
        assert_eq!(base64_encode(b"foob"), "Zm9vYg==");
        assert_eq!(base64_encode(b"fooba"), "Zm9vYmE=");
        assert_eq!(base64_encode(b"foobar"), "Zm9vYmFy");
    }

    #[test]
    fn builtin_resources_have_unique_names_and_load_into_storage() {
        let resources = builtin_scriptlet_resources();
        assert_eq!(resources.len(), 15);
        let mut seen = HashSet::new();
        for res in &resources {
            assert!(res.name.ends_with(".js"), "resource name must end with .js: {}", res.name);
            assert!(seen.insert(res.name.clone()), "duplicate resource identifier: {}", res.name);
            for alias in &res.aliases {
                assert!(alias.ends_with(".js"), "alias must end with .js: {alias}");
                assert!(seen.insert(alias.clone()), "duplicate alias identifier: {alias}");
            }
        }
        // InMemoryResourceStorage rejects duplicates/bad base64 silently or internally; ensure non-empty lookup via Engine.
        let _storage = InMemoryResourceStorage::from_resources(resources);
    }

    #[test]
    fn engine_generates_injected_script_for_matched_domains_and_respects_exceptions() {
        let mut filter_set = FilterSet::new(false);
        filter_set.add_filter_list(
            "\
example.com##+js(set, canRunAds, true)
example.com##+js(aopr, fuckAdBlock)
example.com##+js(nostif, adblock, 1000)
example.com##+js(rc, modal-open, body)
exempt.com##+js(set, canRunAds, true)
exempt.com#@#+js(set, canRunAds, true)
".to_string(),
            ParseOptions::default(),
        );
        let mut engine = Engine::new_with_filter_set(filter_set);
        engine.use_resources(builtin_scriptlet_resources());

        let example_cosmetic = engine.url_cosmetic_resources("https://example.com/article");
        assert!(example_cosmetic.injected_script.contains("__zb_sl_set_constant"));
        assert!(example_cosmetic.injected_script.contains("__zb_sl_aopr"));
        assert!(example_cosmetic.injected_script.contains("__zb_sl_nostif"));
        assert!(example_cosmetic.injected_script.contains("__zb_sl_rc"));

        let other_cosmetic = engine.url_cosmetic_resources("https://other.org/");
        assert!(other_cosmetic.injected_script.trim().is_empty());

        let exempt_cosmetic = engine.url_cosmetic_resources("https://exempt.com/");
        assert!(exempt_cosmetic.injected_script.trim().is_empty());
    }
}
