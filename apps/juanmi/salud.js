/* Conexión con Health Connect (Samsung Health, Google Fit…) en la app de Android.
   - Lee los pasos y km de los últimos días y los pone en la app (se pasan a la tele con la sincronización).
   - Envía cada entrenamiento nuevo (fuerza, spinning, deportes) con su duración y calorías. */
(function () {
  var hayHC = !!window.Salud;
  var SK = 'jb-salud-v1', pend = {}, avisado = false, manual = false;
  function cfg() { try { return JSON.parse(localStorage.getItem(SK)) || {}; } catch (e) { return {}; } }
  function put(o) { try { localStorage.setItem(SK, JSON.stringify(o)); } catch (e) { } }
  function estado() { if (!hayHC) return 'no'; try { return Salud.estado(); } catch (e) { return 'no'; } }
  function listo() {
    try { return typeof S !== 'undefined' && S && S.profile && typeof render === 'function' && typeof save === 'function' && typeof stepsCard === 'function'; }
    catch (e) { return false; }
  }
  function aviso(m) { try { toast(m); } catch (e) { } }
  function dia(off) { var d = new Date(); d.setDate(d.getDate() - off); return d.getFullYear() + '-' + ('0' + (d.getMonth() + 1)).slice(-2) + '-' + ('0' + d.getDate()).slice(-2); }
  function idDe(h) { return String(h.ts || (h.date + '|' + h.day + '|' + h.min)); }
  function hojaAbierta() { var s = document.getElementById('sh'); return !!(s && s.classList.contains('on')); }
  function pintar() {
    try { if (typeof W !== 'undefined' && W) return; } catch (e) { }
    if (hojaAbierta()) return;
    var y = window.scrollY; render(); window.scrollTo(0, y);
  }

  function enviar() {
    if (estado() !== 'ok') return;
    var c = cfg(); c.sent = c.sent || {};
    (S.history || []).forEach(function (h) {
      var id = idDe(h);
      if (c.sent[id] || pend[id]) return;
      pend[id] = 1;
      var fin = h.ts || new Date(h.date + 'T20:00').getTime();
      Salud.guardarEjercicio(JSON.stringify({
        id: id, fin: fin, min: h.min || 1, kcal: h.kcal || 0, titulo: h.day || 'Entrenamiento',
        tipo: h.type === 'spin' ? 'spin' : h.type === 'sport' ? (h.sport || 'otro') : 'fuerza'
      }));
    });
  }
  function sincro() {
    if (estado() !== 'ok') return;
    // Una vez al día se repasan los últimos 30 días; el resto de veces, hoy y ayer
    var c = cfg(), dias = c.repaso === dia(0) ? 2 : 30;
    if (dias > 2) { c.repaso = dia(0); put(c); }
    for (var i = 0; i < dias; i++) {
      try { Salud.leerPasos(dia(i)); } catch (e) { }
      try { Salud.leerDistancia(dia(i)); } catch (e) { }
    }
    // Peso de la báscula (AllFit, Samsung Health...): últimos 60 días
    if (pesoOk()) { try { Salud.leerPesos(Date.now() - 60 * 864e5); } catch (e) { } }
    enviar();
  }

  function pesoOk() { try { return !!(Salud.pesoPermitido && Salud.pesoPermitido()); } catch (e) { return false; } }
  // Llegan los pesos de Health Connect: el último de cada día se apunta en «Peso»
  window.saludPesos = function (lista) {
    if (!listo() || !lista || !lista.length) return;
    var c = cfg(); c.pesoT = c.pesoT || {};
    if (!c.pesoIni) c.pesoIni = Date.now();
    var porDia = {};
    lista.forEach(function (w) { if (w && w.kg >= 20 && w.kg <= 400 && (!porDia[w.d] || w.t > porDia[w.d].t)) porDia[w.d] = w; });
    var cambios = 0, hoyKg = 0;
    Object.keys(porDia).forEach(function (d) {
      var w = porDia[d], ya = (S.weights || []).find(function (x) { return x.date === d; });
      if (w.t <= (c.pesoT[d] || 0)) return;                       // ya apuntado (o corregido a mano después)
      if (ya && !c.pesoT[d] && w.t < c.pesoIni) return;            // al conectar, no tocar lo que ya tenías apuntado
      var kg = Math.round(w.kg * 10) / 10;
      c.pesoT[d] = w.t;
      if (ya && ya.kg === kg) return;
      S.weights = (S.weights || []).filter(function (x) { return x.date !== d; });
      S.weights.push({ date: d, kg: kg });
      cambios++; if (d === dia(0)) hoyKg = kg;
    });
    put(c);
    if (!cambios) return;
    S.weights.sort(function (a, b) { return a.date < b.date ? -1 : 1; });
    save(); pintar();
    aviso(hoyKg ? '⚖️ Peso de la báscula: ' + hoyKg.toLocaleString('es-ES') + ' kg' : '⚖️ ' + cambios + ' peso' + (cambios > 1 ? 's' : '') + ' de la báscula apuntado' + (cambios > 1 ? 's' : ''));
  };

  window.saludPasos = function (d, n) {
    n = Math.round(+n || 0);
    if (manual && d === dia(0)) {
      manual = false;
      aviso(n > 0 ? '👣 Samsung Health: ' + n.toLocaleString('es-ES') + ' pasos hoy' : 'Samsung Health aún no ha enviado pasos de hoy');
    }
    if (!listo() || n <= 0) return;
    S.steps = S.steps || {};
    if ((S.steps[d] || 0) >= n) return;
    S.steps[d] = n;
    save();
    pintar();
  };
  // Los km se guardan en S.km para que viajen a la tele con la sincronización
  function kmDe(d) { try { return (S && S.km && S.km[d]) || 0; } catch (e) { return 0; } }
  var tKm = null;
  window.saludKm = function (d, m) {
    var km = Math.round((+m || 0) / 10) / 100;
    if (!listo() || km <= 0 || km <= kmDe(d)) return;
    S.km = S.km || {}; S.km[d] = km;
    clearTimeout(tKm); tKm = setTimeout(function () { save(); pintar(); }, 300);
  };
  window.saludGuardado = function (id, ok, err) {
    delete pend[id];
    if (ok) {
      var c = cfg(); c.sent = c.sent || {}; c.sent[id] = 1; put(c);
      aviso('Enviado a Samsung Health ✓');
    } else if (!avisado) {
      avisado = true;
      aviso('No se pudo enviar a Samsung Health' + (err ? ': ' + err : ''));
    }
  };
  window.saludPermisos = function (e) {
    if (e === 'ok') { aviso('¡Conectado con Samsung Health! 💪'); sincro(); pintar(); }
    else if (e === 'no') aviso('Este móvil no tiene Health Connect (hace falta Android 14 o superior)');
    else { aviso('Activa los permisos de Juanmi Booster en Health Connect'); try { Salud.abrirAjustes(); } catch (x) { } }
  };
  window.saludError = function (m) { if (manual) { manual = false; aviso('No se pudieron leer los pasos' + (m ? ': ' + m : '')); } };
  window.saludSincronizar = function () {
    if (estado() !== 'ok') { saludConectar(); return; }
    manual = true; aviso('Sincronizando…'); sincro();
  };
  window.saludConectar = function () { try { Salud.pedirPermisos(); } catch (e) { } };

  function ponerKm() {
    var tarjeta = stepsCard;
    stepsCard = function () {
      var h = tarjeta.apply(this, arguments);
      var km = kmDe(dia(0));
      if (km > 0) h = h.replace('</small></span><span class="mut">›</span></button>', ' · 📏 ' + km.toLocaleString('es-ES', { minimumFractionDigits: 1, maximumFractionDigits: 2 }) + ' km</small></span><span class="mut">›</span></button>');
      return h;
    };
  }
  // En la ventana de Pasos (Hoy / Ayer / Anteayer) se ven también los km del día elegido
  function lineaKm(sel) {
    try {
      var old = document.getElementById('kmDia'); if (old) old.remove();
      var km = kmDe(sel), f = document.querySelector('#stIn');
      if (!(km > 0) || !f) return;
      var d = document.createElement('div');
      d.id = 'kmDia'; d.className = 'mut small'; d.style.cssText = 'margin:-4px 2px 12px;font-size:15px';
      d.textContent = '📏 ' + km.toLocaleString('es-ES', { minimumFractionDigits: 1, maximumFractionDigits: 2 }) + ' km ese día';
      f.closest('.field').after(d);
    } catch (e) { }
  }
  function kmEnHoja() {
    try {
      var abrir = A.stepsOpen, dia_ = A.stD;
      A.stepsOpen = function (v) { var r = abrir.apply(this, arguments); lineaKm(/^\d{4}-\d\d-\d\d$/.test(v || '') ? v : today()); return r; };
      A.stD = function (v) {
        var r = dia_.apply(this, arguments);
        // En la tele el número se enseña en un recuadro propio: actualizarlo también con los pasos de ese día
        try {
          var fila = document.querySelector('.tvnum[data-for=stIn]'), inp = document.getElementById('stIn');
          if (fila && inp) { var n = stepsOf(v) || 0; inp.value = String(n); var b = fila.querySelector('b'); if (b) b.textContent = String(n); }
        } catch (e) { }
        lineaKm(v); return r;
      };
    } catch (e) { }
  }
  function iniciar() {
    kmEnHoja();
    // km antiguos guardados aparte: pasarlos a S.km
    try {
      var viejo = JSON.parse(localStorage.getItem('jb-salud-km'));
      if (viejo) { S.km = Object.assign({}, viejo, S.km || {}); localStorage.removeItem('jb-salud-km'); save(); }
    } catch (e) { }
    ponerKm();
    if (estado() === 'no') { pintar(); return; }   // tele o móvil sin Health Connect: solo mostrar los km
    // Lo que ya estaba en el historial antes de conectar no se envía (para no duplicar).
    // Lo que ya estaba en el historial antes de conectar no se envía (para no duplicar).
    var c = cfg();
    if (!c.inicio) {
      c.inicio = Date.now(); c.sent = c.sent || {};
      (S.history || []).forEach(function (h) { c.sent[idDe(h)] = 1; });
      put(c);
    }
    var tarjeta = stepsCard;
    stepsCard = function () {
      var h = tarjeta.apply(this, arguments);
      if (estado() === 'ok' && !pesoOk()) h += '<button class="card actbtn" onclick="saludConectar()"><span style="font-size:24px">⚖️</span><span style="flex:1;text-align:left"><b>Conectar báscula</b><small class="mut" style="display:block">El peso de tu báscula (AllFit, Samsung Health…) se apuntará solo</small></span><span class="mut">›</span></button>';
      if (estado() === 'ok') return h + '<button class="card actbtn" onclick="saludSincronizar()" style="padding:10px 14px"><span style="font-size:20px">🔄</span><span style="flex:1;text-align:left"><b>Sincronizar con Samsung Health</b><small class="mut" style="display:block">Coge ahora los pasos y envía los entrenos pendientes</small></span></button>';
      return h + '<button class="card actbtn" onclick="saludConectar()"><span style="font-size:24px">🔗</span><span style="flex:1;text-align:left"><b>Conectar con Samsung Health</b><small class="mut" style="display:block">Tus pasos se pondrán solos y tus entrenos aparecerán en Samsung Health</small></span><span class="mut">›</span></button>';
    };
    var guardar = save;
    save = function () { var r = guardar.apply(this, arguments); setTimeout(enviar, 400); return r; };
    document.addEventListener('visibilitychange', function () { if (!document.hidden) sincro(); });
    pintar();
    sincro();
  }
  var n = 0, t = setInterval(function () {
    if (listo()) { clearInterval(t); iniciar(); }
    else if (++n > 120) clearInterval(t);
  }, 500);
})();
