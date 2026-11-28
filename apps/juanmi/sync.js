/* Sincronización entre aparatos (móvil ⇄ tele) con Firebase Firestore.
   Cada pareja de aparatos comparte un código (p. ej. K7QM-4XHP). Los datos van comprimidos
   en sync/<código>. Si los dos aparatos han cambiado cosas, se juntan (entrenos, comidas,
   pasos, pesos…) en vez de pisarse. */
(function () {
  var PROY = 'juanmi-booster', CLAVE = 'AIzaSyAanNg7D077gftPo-DyDKzqycihj039FBc';
  var MK = 'jb-sync', DATOS = 'juanmi-booster-v1';
  var ABC = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';

  function meta() { try { return JSON.parse(localStorage.getItem(MK)) || {}; } catch (e) { return {}; } }
  function putMeta(m) { try { localStorage.setItem(MK, JSON.stringify(m)); } catch (e) { } }
  function listo() { try { return typeof S !== 'undefined' && typeof save === 'function' && typeof render === 'function'; } catch (e) { return false; } }
  function aviso(t) { try { toast(t); } catch (e) { } }
  function url(c) { return 'https://firestore.googleapis.com/v1/projects/' + PROY + '/databases/(default)/documents/sync/' + c + '?key=' + CLAVE; }
  function limpio(c) { return String(c || '').toUpperCase().replace(/[^A-Z0-9]/g, ''); }
  function bonito(c) { return c.slice(0, 4) + '-' + c.slice(4); }
  function nuevoCodigo() {
    var a = new Uint32Array(8), s = '';
    try { crypto.getRandomValues(a); } catch (e) { for (var i = 0; i < 8; i++) a[i] = Math.random() * 4294967296; }
    for (var j = 0; j < 8; j++) s += ABC[a[j] % ABC.length];
    return s;
  }

  // ---- compresión (gzip + base64) ----
  function b64(buf) { var b = new Uint8Array(buf), s = ''; for (var i = 0; i < b.length; i += 0x8000) s += String.fromCharCode.apply(null, b.subarray(i, i + 0x8000)); return btoa(s); }
  function deB64(t) { var s = atob(t), b = new Uint8Array(s.length); for (var i = 0; i < s.length; i++) b[i] = s.charCodeAt(i); return b; }
  function comprimir(txt) {
    if (typeof CompressionStream === 'undefined') return Promise.resolve(null);
    var cs = new CompressionStream('gzip'), w = cs.writable.getWriter();
    w.write(new TextEncoder().encode(txt)); w.close();
    return new Response(cs.readable).arrayBuffer().then(b64);
  }
  function descomprimir(t) {
    var ds = new DecompressionStream('gzip'), w = ds.writable.getWriter();
    w.write(deB64(t)); w.close();
    return new Response(ds.readable).text();
  }

  // ---- Firestore (REST) ----
  function bajar(c) {
    return fetch(url(c)).then(function (r) {
      if (r.status === 404) return null;
      if (!r.ok) throw new Error('Error ' + r.status);
      return r.json();
    }).then(function (j) {
      if (!j || !j.fields) return { st: null, ut: null };
      var f = j.fields, ut = j.updateTime || null;
      if (f.z && f.z.bytesValue) return descomprimir(f.z.bytesValue).then(function (t) { return { st: JSON.parse(t), ut: ut }; });
      if (f.j && f.j.stringValue) return { st: JSON.parse(f.j.stringValue), ut: ut };
      return { st: null, ut: ut };
    });
  }
  function Choque() { this.choque = true; }
  // ut = updateTime que leímos: si otro aparato ha escrito entre medias, Firestore lo rechaza y se vuelve a juntar
  function subir(c, st, ut) {
    var txt = JSON.stringify(st);
    return comprimir(txt).then(function (z) {
      var fields = { u: { integerValue: String(st.updatedAt || Date.now()) }, d: { stringValue: esTele() ? 'tele' : 'movil' } };
      if (z) fields.z = { bytesValue: z }; else fields.j = { stringValue: txt };
      return fetch(url(c) + (ut ? '&currentDocument.updateTime=' + encodeURIComponent(ut) : '&currentDocument.exists=false'), {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', 'X-HTTP-Method-Override': 'PATCH' },
        body: JSON.stringify({ fields: fields })
      });
    }).then(function (r) {
      if (r.ok) return;
      return r.text().then(function (t) {
        if (r.status === 400 && /FAILED_PRECONDITION|precondition/i.test(t) || r.status === 409 || /ALREADY_EXISTS/.test(t)) throw new Choque();
        throw new Error('Error ' + r.status + ' ' + t.slice(0, 120));
      });
    });
  }
  function esTele() { return /tv\.html/i.test(location.pathname); }

  // ---- juntar dos estados ----
  function porClave(arr, k) { var m = {}, out = []; (arr || []).forEach(function (x) { if (!x) return; var c = k(x); if (!(c in m)) { m[c] = 1; out.push(x); } }); return out; }
  function ultimoEntreno(st) { var t = 0; (st.history || []).forEach(function (h) { if (h.type !== 'spin' && h.type !== 'sport' && (h.ts || 0) > t) t = h.ts; }); return t; }
  function juntar(a, b, mandaB) {
    var n = mandaB || (b.updatedAt || 0) > (a.updatedAt || 0) ? b : a, o = n === a ? b : a;
    var r = JSON.parse(JSON.stringify(n));
    r.history = porClave([].concat(n.history || [], o.history || []), function (h) { return String(h.ts || (h.date + '|' + h.day + '|' + h.min)); })
      .sort(function (x, y) { return (x.ts || 0) - (y.ts || 0); });
    r.log = {};
    [n.log || {}, o.log || {}].forEach(function (L) { Object.keys(L).forEach(function (d) { r.log[d] = porClave([].concat(r.log[d] || [], L[d] || []), function (e) { return e.id || JSON.stringify(e); }); }); });
    ['steps', 'water', 'km'].forEach(function (k) {
      r[k] = Object.assign({}, o[k] || {});
      Object.keys(n[k] || {}).forEach(function (d) { r[k][d] = Math.max(+n[k][d] || 0, +(r[k][d]) || 0); });
    });
    r.weights = porClave([].concat(n.weights || [], o.weights || []), function (w) { return w.date; }).sort(function (x, y) { return x.date < y.date ? -1 : 1; });
    r.eaten = Object.assign({}, o.eaten || {});
    Object.keys(n.eaten || {}).forEach(function (d) { r.eaten[d] = porClave([].concat(n.eaten[d] || [], r.eaten[d] || []), String); });
    r.customFoods = porClave([].concat(n.customFoods || [], o.customFoods || []), function (f) { return f.id || f.n; });
    // el siguiente entreno lo marca el aparato donde se entrenó por última vez
    var src = ultimoEntreno(a) >= ultimoEntreno(b) ? a : b;
    if (src.nextDay != null) r.nextDay = src.nextDay;
    r.updatedAt = Date.now();
    return r;
  }

  // ---- ciclo de sincronización ----
  var ocupado = false, otraVez = false, tSubir = null;
  function adoptar(st) {
    S = st;
    try { localStorage.setItem(DATOS, JSON.stringify(st)); } catch (e) { }
    pintar();
  }
  function pintar() {
    try { if (typeof W !== 'undefined' && W) return; } catch (e) { }
    var sh = document.getElementById('sh'); if (sh && sh.classList.contains('on')) return;
    try { var y = window.scrollY; render(); window.scrollTo(0, y); } catch (e) { }
  }
  function sincronizar(manual, intento) {
    var m = meta();
    if (!m.code || !listo()) return Promise.resolve();
    if (ocupado && !intento) { otraVez = true; return Promise.resolve(); }
    ocupado = true;
    return bajar(m.code).then(function (res) {
      var rem = res.st, ut = res.ut;
      var loc = S && S.profile ? S : null;
      var base = m.base || 0, sucio = loc && (loc.updatedAt || 0) > base;
      var remNuevo = rem && rem.profile && (rem.updatedAt || 0) > base;
      if (!loc && rem && rem.profile) { adoptar(rem); m.base = rem.updatedAt || 0; }
      else if (remNuevo && !sucio) { adoptar(rem); m.base = rem.updatedAt || 0; }
      else if (remNuevo && sucio) {
        var j = juntar(loc, rem); adoptar(j);
        return subir(m.code, j, ut).then(function () { m.base = j.updatedAt; });
      }
      else if (loc && (sucio || !rem)) {
        return subir(m.code, loc, ut).then(function () { m.base = loc.updatedAt || 0; });
      }
    }).then(function () {
      m.last = Date.now(); m.err = ''; putMeta(m);
      if (manual) aviso('Sincronizado ✅');
    }).catch(function (e) {
      if (e && e.choque && (intento || 0) < 4) return sincronizar(manual, (intento || 0) + 1).then(function () { throw 'hecho'; });
      m.err = String(e && e.message || e); putMeta(m);
      if (manual) aviso('No se ha podido sincronizar: ' + m.err);
    }).catch(function (e) { if (e !== 'hecho') throw e; }).then(function () {
      if (intento) return;
      ocupado = false;
      if (otraVez) { otraVez = false; return sincronizar(); }
    });
  }
  window.syncAhora = function () { return sincronizar(true).then(pintarHoja); };

  // ---- ventana de ajustes ----
  function hoja() {
    var d = document.getElementById('syncHoja');
    if (d) return d;
    d = document.createElement('div');
    d.id = 'syncHoja';
    d.style.cssText = 'position:fixed;inset:0;z-index:9999;background:rgba(0,0,0,.6);display:none;align-items:flex-end;justify-content:center';
    d.innerHTML = '<div style="background:#14161c;color:#f2f2f2;width:100%;max-width:560px;border-radius:22px 22px 0 0;padding:22px 20px calc(22px + env(safe-area-inset-bottom));font-family:inherit;max-height:90vh;overflow:auto" id="syncCaja"></div>';
    d.addEventListener('click', function (e) { if (e.target === d) cerrar(); });
    document.body.appendChild(d);
    return d;
  }
  function cerrar() { var d = document.getElementById('syncHoja'); if (d) d.style.display = 'none'; }
  window.syncCerrar = cerrar;
  var B = 'display:block;width:100%;border:0;border-radius:14px;padding:15px;font-size:16px;font-weight:700;margin-top:10px;cursor:pointer;font-family:inherit;';
  var B1 = B + 'background:#ff5a1f;color:#fff', B2 = B + 'background:#232733;color:#f2f2f2';
  function hace(t) {
    if (!t) return 'todavía no';
    var s = Math.round((Date.now() - t) / 1000);
    if (s < 60) return 'hace un momento'; if (s < 3600) return 'hace ' + Math.round(s / 60) + ' min';
    return new Date(t).toLocaleString('es-ES', { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' });
  }
  function pintarHoja() {
    var c = document.getElementById('syncCaja'); if (!c) return;
    var m = meta();
    if (m.code) {
      c.innerHTML = '<h2 style="margin:0 0 6px;font-size:24px">📲 Móvil y tele unidos</h2>'
        + '<div style="opacity:.75;font-size:14px;margin-bottom:14px">Tus entrenos, comidas, pasos y pesos se pasan solos entre los aparatos con este código.</div>'
        + '<div style="text-align:center;font-size:40px;font-weight:800;letter-spacing:4px;padding:16px;border-radius:16px;background:#0b0d12;border:1px solid #2a2f3b">' + bonito(m.code) + '</div>'
        + '<div style="opacity:.75;font-size:14px;margin-top:10px;text-align:center">Última vez: ' + hace(m.last) + (m.err ? '<br><span style="color:#ff7a7a">Último error: ' + m.err.replace(/</g, '&lt;') + '</span>' : '') + '</div>'
        + '<div style="opacity:.75;font-size:14px;margin-top:10px">Para unir otro aparato: abre allí Juanmi Booster → Ajustes → 📲 Sincronizar móvil y tele → <b>Tengo un código</b> y escribe el de arriba.</div>'
        + '<button style="' + B1 + '" onclick="syncAhora()">🔄 Sincronizar ahora</button>'
        + '<button style="' + B2 + '" onclick="syncQuitar()">Desunir este aparato</button>'
        + '<button style="' + B2 + '" onclick="syncCerrar()">Cerrar</button>';
    } else {
      c.innerHTML = '<h2 style="margin:0 0 6px;font-size:24px">📲 Sincronizar móvil y tele</h2>'
        + '<div style="opacity:.75;font-size:14px;margin-bottom:6px">Une el móvil y la tele para que los entrenos, comidas, pasos y pesos estén iguales en los dos.</div>'
        + '<div style="opacity:.75;font-size:14px">1️⃣ En el aparato donde tienes tus datos (normalmente el móvil) pulsa <b>Crear código</b>.<br>2️⃣ En el otro, pulsa <b>Tengo un código</b> y escríbelo.</div>'
        + '<button style="' + B1 + '" onclick="syncCrear()">✨ Crear código</button>'
        + '<div style="margin-top:16px;font-weight:700">Tengo un código</div>'
        + '<input id="syncCod" placeholder="XXXX-XXXX" autocomplete="off" autocapitalize="characters" style="width:100%;box-sizing:border-box;margin-top:8px;padding:14px;border-radius:12px;border:1px solid #2a2f3b;background:#0b0d12;color:#fff;font-size:24px;letter-spacing:3px;text-align:center;font-family:inherit">'
        + '<button style="' + B2 + '" onclick="syncUnir()">Unir con ese código</button>'
        + '<button style="' + B2 + '" onclick="syncCerrar()">Cerrar</button>';
    }
  }
  window.syncAbrir = function () { hoja().style.display = 'flex'; pintarHoja(); };
  window.syncCrear = function () {
    var m = meta(); m.code = nuevoCodigo(); m.base = 0; putMeta(m);
    pintarHoja(); aviso('Código creado. Subiendo tus datos…');
    sincronizar(true).then(pintarHoja);
  };
  window.syncUnir = function () {
    var c = limpio((document.getElementById('syncCod') || {}).value);
    if (c.length !== 8) { aviso('El código tiene 8 letras y números (XXXX-XXXX)'); return; }
    aviso('Buscando ese código…');
    bajar(c).then(function (res) {
      var rem = res.st;
      if (!rem) { aviso('No existe ese código. Revísalo en el otro aparato.'); return; }
      var m = meta(); m.code = c; m.base = 0; putMeta(m);
      // primera unión: se juntan los datos de los dos aparatos
      if (S && S.profile) { var j = juntar(S, rem, true); adoptar(j); return subir(c, j, res.ut).then(function () { m.base = j.updatedAt; m.last = Date.now(); putMeta(m); }); }
      adoptar(rem); m.base = rem.updatedAt || 0; m.last = Date.now(); putMeta(m);
    }).then(function () { if (meta().code === c) { aviso('¡Unidos! ✅'); pintarHoja(); } })
      .catch(function (e) { aviso('No se ha podido: ' + (e && e.message || e)); });
  };
  window.syncQuitar = function () {
    if (!confirm('¿Desunir este aparato? Tus datos se quedan aquí, pero dejarán de pasarse al otro.')) return;
    putMeta({}); pintarHoja();
  };

  // ---- arranque ----
  function iniciar() {
    var guardar = save;
    save = function () {
      var r = guardar.apply(this, arguments);
      if (meta().code) { clearTimeout(tSubir); tSubir = setTimeout(function () { sincronizar(); }, 2500); }
      return r;
    };
    document.addEventListener('visibilitychange', function () { if (!document.hidden) sincronizar(); });
    setInterval(function () { if (!document.hidden) sincronizar(); }, 60000);
    sincronizar();
    // Aparato recién instalado (sin datos): botón para unirse directamente
    if (!(S && S.profile) && !meta().code) {
      var b = document.createElement('button');
      b.textContent = '📲 Ya uso Juanmi Booster en otro aparato';
      b.style.cssText = 'position:fixed;left:50%;transform:translateX(-50%);bottom:calc(16px + env(safe-area-inset-bottom));z-index:9998;border:0;border-radius:999px;padding:14px 22px;font-size:16px;font-weight:700;background:#232733;color:#fff;box-shadow:0 6px 24px rgba(0,0,0,.5);font-family:inherit';
      b.onclick = function () { syncAbrir(); };
      document.body.appendChild(b);
      var q = setInterval(function () { if ((S && S.profile) || meta().code) { b.remove(); clearInterval(q); } }, 1500);
    }
  }
  var n = 0, t = setInterval(function () {
    if (listo()) { clearInterval(t); iniciar(); }
    else if (++n > 120) clearInterval(t);
  }, 500);
})();
