/* Puente entre las páginas web y Android: guardar archivos, copiar, compartir, imprimir
   y sustitutos de las funciones que solo existían dentro de Claude. */
(function () {
  var B = window.AndroidApp;
  if (!B) return;

  /* Botón "atrás" de Android: primero cierra la ventana que esté abierta en la página.
     Cada app puede definir window.atrasApp() (devuelve true si ha hecho algo). */
  window.__atrasGenerico = function () {
    var vw = innerWidth, vh = innerHeight, mejor = null, mejorZ = -1;
    var todos = document.body ? document.body.querySelectorAll('*') : [];
    for (var i = 0; i < todos.length; i++) {
      var el = todos[i], cs = getComputedStyle(el);
      if (cs.position !== 'fixed' || cs.display === 'none' || cs.visibility === 'hidden' || +cs.opacity === 0 || cs.pointerEvents === 'none') continue;
      var r = el.getBoundingClientRect();
      if (r.width < vw * 0.6 || r.height < vh * 0.35) continue;
      var z = parseInt(cs.zIndex, 10) || 0;
      if (z >= mejorZ) { mejor = el; mejorZ = z; }
    }
    if (!mejor) return false;
    var re = /^(✕|×|✖|x|cerrar|cancelar|volver|atr[aá]s|←|close|no, dejarlo|no)(\b|\s|$)/i;
    var bs = mejor.querySelectorAll('button,a,[role=button],[onclick],[data-a]'), cand = null;
    for (var j = 0; j < bs.length; j++) {
      var b = bs[j], rb = b.getBoundingClientRect();
      if (!rb.width || !rb.height) continue;
      var t = (b.textContent || '').trim(), lab = (b.getAttribute('aria-label') || b.getAttribute('title') || '');
      if (re.test(t) || /cerrar|close|volver|salir/i.test(lab)) { cand = b; if (/^(✕|×|✖|cerrar|close)/i.test(t) || /cerrar|close/i.test(lab)) break; }
    }
    if (!cand) cand = mejor.querySelector('[data-a*="lose"],[data-act*="lose"],[data-a*="errar"],[data-act*="errar"]');
    if (cand) { cand.click(); return true; }
    return false;
  };
  /* Sin ventanas abiertas: si hay una barra de pestañas y no estás en la primera, ir a la primera (el menú principal) */
  window.__atrasPestana = function () {
    var navs = document.querySelectorAll('nav');
    for (var i = 0; i < navs.length; i++) {
      var n = navs[i], r = n.getBoundingClientRect();
      if (!r.width || !r.height || /filtr/i.test(n.getAttribute('aria-label') || '')) continue;
      var bs = [].filter.call(n.querySelectorAll('button,a,[role=tab]'), function (b) { var q = b.getBoundingClientRect(); return q.width && q.height; });
      if (bs.length < 2) continue;
      var act = -1;
      for (var j = 0; j < bs.length; j++) {
        var b = bs[j];
        if (/(^|\s)(on|active|activa|sel|selected|current|actual)(\s|$)/.test(b.className || '') || b.getAttribute('aria-selected') === 'true' || b.getAttribute('aria-current')) { act = j; break; }
      }
      if (act > 0) { bs[0].click(); return true; }
    }
    return false;
  };

  /* Archivos que te mandan con «Compartir» / «Abrir con»: window.leerCompartidos() → Promise<File[]> */
  window.leerCompartidos = function () {
    var C = window.Compartido;
    if (!C || !C.cuantos) return Promise.resolve([]);
    return new Promise(function (ok) {
      var out = [], n = C.cuantos(), k = 0, TR = 524288;
      (function sig() {
        if (k >= n) { try { C.limpiar(); } catch (e) {} return ok(out); }
        var inf = {}; try { inf = JSON.parse(C.info(k) || '{}'); } catch (e) {}
        var partes = [], pos = 0;
        (function tr() {
          var b = '';
          try { b = C.trozo(k, pos, TR); } catch (e) {}
          if (b) {
            var s = atob(b), u = new Uint8Array(s.length);
            for (var j = 0; j < s.length; j++) u[j] = s.charCodeAt(j);
            partes.push(u); pos += u.length;
            if (u.length === TR) return setTimeout(tr, 0);
          }
          if (pos) { try { out.push(new File(partes, inf.nombre || 'archivo', { type: inf.tipo || '' })); } catch (e) {} }
          k++; setTimeout(sig, 0);
        })();
      })();
    });
  };

  /* Las llamadas a Google (Gemini) se hacen desde Android: dentro de la app el navegador no puede llegar bien. */
  if (B.http && window.fetch) {
    var origFetch = window.fetch.bind(window), httpN = 0, httpCb = {};
    window.__httpFin = function (id, code, txt) {
      var cb = httpCb[id]; delete httpCb[id]; if (!cb) return;
      if (!code) cb.no(new TypeError('Sin conexión: ' + txt));
      else cb.si(new Response(txt, { status: code, headers: { 'Content-Type': 'application/json' } }));
    };
    window.fetch = function (input, init) {
      var url = typeof input === 'string' ? input : (input && input.url) || '';
      if (!/^https:\/\/[^\/]*googleapis\.com\//i.test(url)) return origFetch(input, init);
      init = init || {};
      var h = {};
      try {
        if (init.headers) {
          if (typeof Headers !== 'undefined' && init.headers instanceof Headers) init.headers.forEach(function (v, k) { h[k] = v; });
          else for (var k in init.headers) h[k] = init.headers[k];
        }
      } catch (e) { }
      return new Promise(function (si, no) {
        var id = 'h' + (++httpN);
        httpCb[id] = { si: si, no: no };
        if (init.signal) init.signal.addEventListener('abort', function () {
          if (httpCb[id]) { delete httpCb[id]; var e = new Error('Cancelado'); e.name = 'AbortError'; no(e); }
        });
        B.http(id, init.method || 'GET', url, JSON.stringify(h), typeof init.body === 'string' ? init.body : '');
      });
    };
  }

  /* Widget de la pantalla de inicio: cada app define window.widgetDatos() con su resumen.
     Se manda al abrir, cada vez que la app guarda algo y al salir de ella. */
  if (B.widget) {
    var wT = null;
    var wEnviar = function () {
      clearTimeout(wT); wT = null;
      if (typeof window.widgetDatos !== 'function') return;
      try {
        var o = window.widgetDatos();
        if (o && typeof o.then === 'function') o.then(function (r) { if (r) B.widget(JSON.stringify(r)); }).catch(function () {});
        else if (o) B.widget(JSON.stringify(o));
      } catch (e) {}
    };
    window.actualizarWidget = function () { clearTimeout(wT); wT = setTimeout(wEnviar, 800); };
    try {
      var sI = Storage.prototype.setItem;
      Storage.prototype.setItem = function () {
        var r = sI.apply(this, arguments);
        try { if (this === window.localStorage) window.actualizarWidget(); } catch (e) {}
        return r;
      };
    } catch (e) {}
    document.addEventListener('visibilitychange', function () { if (document.hidden) wEnviar(); else window.actualizarWidget(); });
    window.addEventListener('load', function () { setTimeout(wEnviar, 2500); });
  }

  /* Copias de seguridad hechas con otras apps (web to app, WhatsApp, notas...) a veces llegan
     "estropeadas": codificadas como enlace (%7B...), con marcas invisibles o comillas tipográficas.
     Si el texto normal falla, se intenta limpiar antes de rendirse. */
  var origParse = JSON.parse;
  JSON.parse = function (text, reviver) {
    try { return origParse.call(JSON, text, reviver); } catch (err) {
      if (typeof text !== 'string' || text.length < 2) throw err;
      var t = text.replace(/^﻿/, '').replace(/[​-‍⁠]/g, '').trim();
      if (/^data:/i.test(t)) t = t.replace(/^data:[^,]*,/i, '');
      if (/^%7B/i.test(t) || /^%5B/i.test(t)) { try { t = decodeURIComponent(t); } catch (e) {} }
      var cut = function (x) {
        var i = x.indexOf('{'), j = x.lastIndexOf('}'), k = x.indexOf('[');
        if (k >= 0 && (i < 0 || k < i)) { i = k; j = x.lastIndexOf(']'); }
        return i >= 0 && j > i ? x.slice(i, j + 1) : x;
      };
      var tries = [t, cut(t)];
      var q = t.replace(/[\u201C\u201D\u201E\u00AB\u00BB]/g, '"').replace(/[\u2018\u2019]/g, "'");
      tries.push(q, cut(q));
      for (var n = 0; n < tries.length; n++) {
        try { return origParse.call(JSON, tries[n], reviver); } catch (e2) {}
      }
      throw err;
    }
  };

  function toDataUrl(blob, cb) {
    var r = new FileReader();
    r.onload = function () { cb(r.result); };
    r.readAsDataURL(blob);
  }
  function saveAny(name, href) {
    if (href.indexOf('data:') === 0) { B.saveDataUrl(name, href); return; }
    fetch(href).then(function (r) { return r.blob(); })
      .then(function (b) { toDataUrl(b, function (d) { B.saveDataUrl(name, d); }); })
      .catch(function () { B.toast('No se pudo guardar el archivo'); });
  }
  window.__androidSave = saveAny;

  /* Guardar un archivo directamente (lo usan las apps para sus copias de seguridad) */
  window.androidSaveFile = function (name, text, mime) { B.saveText(name, String(text), mime || 'application/json'); };

  /* Almacenamiento persistente de Claude -> localStorage */
  if (!window.storage) {
    var P = '__st_';
    window.storage = {
      get: function (k) {
        var v = localStorage.getItem(P + k);
        return Promise.resolve(v === null ? null : { key: k, value: v, shared: false });
      },
      set: function (k, v) {
        localStorage.setItem(P + k, typeof v === 'string' ? v : JSON.stringify(v));
        return Promise.resolve({ key: k, value: v, shared: false });
      },
      'delete': function (k) {
        localStorage.removeItem(P + k);
        return Promise.resolve({ key: k, deleted: true, shared: false });
      },
      list: function (prefix) {
        prefix = prefix || '';
        var keys = [];
        for (var i = 0; i < localStorage.length; i++) {
          var k = localStorage.key(i);
          if (k && k.indexOf(P + prefix) === 0) keys.push(k.slice(P.length));
        }
        return Promise.resolve({ keys: keys, prefix: prefix, shared: false });
      }
    };
  }

  /* Portapapeles */
  try {
    Object.defineProperty(navigator, 'clipboard', {
      configurable: true,
      value: {
        writeText: function (t) { B.copy(String(t)); return Promise.resolve(); },
        readText: function () { return Promise.resolve(B.paste()); },
        write: function () { return Promise.reject(new Error('No disponible')); }
      }
    });
  } catch (e) {}
  var oldExec = document.execCommand ? document.execCommand.bind(document) : null;
  document.execCommand = function (cmd) {
    if (String(cmd).toLowerCase() === 'copy') {
      var s = window.getSelection ? String(window.getSelection()) : '';
      var a = document.activeElement;
      if (!s && a && (a.tagName === 'TEXTAREA' || a.tagName === 'INPUT')) s = a.value.substring(a.selectionStart, a.selectionEnd) || a.value;
      B.copy(s);
      return true;
    }
    return oldExec ? oldExec.apply(document, arguments) : false;
  };

  /* Compartir e imprimir */
  navigator.share = function (d) {
    d = d || {};
    if (d.files && d.files.length) {
      toDataUrl(d.files[0], function (u) { B.shareFile(d.files[0].name || 'archivo', u, d.text || ''); });
      return Promise.resolve();
    }
    B.share(d.title || '', [d.text, d.url].filter(Boolean).join('\n'));
    return Promise.resolve();
  };
  navigator.canShare = function () { return true; };
  window.print = function () { B.print(); };

  /* Descargas con <a download> (copias de seguridad, CSV, PDF...) */
  document.addEventListener('click', function (e) {
    var a = e.target && e.target.closest ? e.target.closest('a[download]') : null;
    if (!a) return;
    var href = a.href || '';
    if (/^(blob:|data:)/.test(href)) { e.preventDefault(); saveAny(a.getAttribute('download') || 'archivo', href); }
  }, true);
  var origClick = HTMLAnchorElement.prototype.click;
  HTMLAnchorElement.prototype.click = function () {
    if (this.hasAttribute('download') && /^(blob:|data:)/.test(this.href || '')) {
      saveAny(this.getAttribute('download') || 'archivo', this.href);
      return;
    }
    return origClick.call(this);
  };

  /* window.open de enlaces externos -> abrir fuera */
  var origOpen = window.open;
  window.open = function (url) {
    if (url && /^(https?:|tel:|mailto:|whatsapp:|geo:|intent:)/.test(String(url))) { B.openExternal(String(url)); return null; }
    if (url && /^(blob:|data:)/.test(String(url))) { saveAny('archivo', String(url)); return null; }
    return origOpen ? origOpen.apply(window, arguments) : null;
  };
})();
