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
    if (pesoOk()) {
      try { Salud.leerPesos(Date.now() - 60 * 864e5); } catch (e) { }
      try { if (Salud.leerCuerpo) Salud.leerCuerpo(Date.now() - 60 * 864e5); } catch (e) { }
    }
    enviar();
  }

  function pesoOk() { try { return !!(Salud.pesoPermitido && Salud.pesoPermitido()); } catch (e) { return false; } }
  // Llegan los pesos de Health Connect: el último de cada día se apunta en «Peso»
  var manualPeso = false;
  window.saludPesosError = function (m) { if (manualPeso) { manualPeso = false; aviso('No se pudo leer el peso: ' + m); } };
  window.saludPesos = function (lista) {
    if (manualPeso) {
      manualPeso = false;
      if (!lista || !lista.length) aviso('Health Connect no tiene pesos. En Samsung Health → Ajustes → Health Connect, deja que comparta el Peso');
      else { var ul = lista.reduce(function (a, b) { return b.t > a.t ? b : a; }); aviso('⚖️ Último peso en Health Connect: ' + (Math.round(ul.kg * 10) / 10).toLocaleString('es-ES') + ' kg (' + ul.d.split('-').reverse().slice(0, 2).join('/') + ')'); }
    }
    if (!listo() || !lista || !lista.length) return;
    var c = cfg(); c.pesoT = c.pesoT || {};
    if (!c.pesoIni) c.pesoIni = Date.now();
    var porDia = {};
    lista.forEach(function (w) { if (w && w.kg >= 20 && w.kg <= 400 && (!porDia[w.d] || w.t > porDia[w.d].t)) porDia[w.d] = w; });
    var cambios = 0, hoyKg = 0;
    Object.keys(porDia).forEach(function (d) {
      var w = porDia[d], ya = (S.weights || []).find(function (x) { return x.date === d; });
      if (w.t <= (c.pesoT[d] || 0)) return;                       // ya apuntado (o corregido a mano después)
      if (ya && !c.pesoT[d] && w.t < c.pesoIni && d < dia(1)) return;   // al conectar, no tocar lo apuntado en días anteriores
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

  // Composición corporal: grasa %, masa magra, hueso y agua en kg, metabolismo basal (kcal), altura (m)
  var tCuerpo = null;
  window.saludCuerpo = function (tipo, lista) {
    if (!listo() || !lista || !lista.length) return;
    var cambio = false;
    if (tipo === 'altura') {
      var u = lista.reduce(function (a, b) { return b.t > a.t ? b : a; });
      if (u.v > 1 && u.v < 2.5 && S.bodyH !== Math.round(u.v * 100)) { S.bodyH = Math.round(u.v * 100); cambio = true; }
    } else {
      var porDia = {};
      lista.forEach(function (w) { if (w && w.v > 0 && (!porDia[w.d] || w.t > porDia[w.d].t)) porDia[w.d] = w; });
      S.body = S.body || {};
      Object.keys(porDia).forEach(function (d) {
        var v = tipo === 'basal' ? Math.round(porDia[d].v) : Math.round(porDia[d].v * 10) / 10;
        var b = S.body[d] = S.body[d] || {};
        if (b[tipo] !== v) { b[tipo] = v; cambio = true; }
      });
    }
    if (cambio) { clearTimeout(tCuerpo); tCuerpo = setTimeout(function () { save(); pintar(); }, 400); }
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
    manual = true; manualPeso = pesoOk(); aviso('Sincronizando…');
    if (!pesoOk()) { saludConectar(); return; }   // falta el permiso del peso: pedirlo
    sincro();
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
  /* ---------- Tarjeta de peso en la pantalla principal y ficha con el historial ---------- */
  function pesos() { return (S.weights || []).slice().sort(function (a, b) { return a.date < b.date ? -1 : 1; }); }
  function n1(v, dec) { return (+v).toLocaleString('es-ES', { minimumFractionDigits: dec == null ? 1 : dec, maximumFractionDigits: dec == null ? 1 : dec }); }
  function fechaCorta(d) { var p = d.split('-'); return p[2] + '/' + p[1]; }
  function altura() { var h = S.bodyH || (S.profile && +S.profile.height) || 0; return h > 100 && h < 250 ? h : 0; }
  function imcDe(kg) { var h = altura(); return h ? kg / Math.pow(h / 100, 2) : 0; }
  function imcTxt(i) { return i < 18.5 ? 'Bajo peso' : i < 25 ? 'Normal' : i < 30 ? 'Sobrepeso' : 'Obesidad'; }
  function cuerpo(d) { return (S.body || {})[d] || {}; }
  function pesoCard() {
    var W = pesos(), u = W[W.length - 1];
    if (!u) return '<button class="card actbtn" onclick="pesoAbrir()"><span style="font-size:24px">⚖️</span><span style="flex:1;text-align:left"><b>Peso</b><small class="mut" style="display:block">Apunta tu peso o conecta tu báscula</small></span><span class="mut">›</span></button>';
    var ant = W[W.length - 2], dif = ant ? Math.round((u.kg - ant.kg) * 10) / 10 : 0, c = cuerpo(u.date), extra = [];
    if (dif) extra.push((dif > 0 ? '▲ +' : '▼ ') + n1(dif) + ' kg');
    if (c.grasa) extra.push('Grasa ' + n1(c.grasa) + ' %');
    var i = imcDe(u.kg); if (i) extra.push('IMC ' + n1(i));
    return '<button class="card actbtn" onclick="pesoAbrir()"><span style="font-size:24px">⚖️</span><span style="flex:1;text-align:left;min-width:0"><b>' + n1(u.kg) + ' kg</b>' +
      '<small class="mut" style="display:block">' + (u.date === dia(0) ? 'Hoy' : fechaCorta(u.date)) + (extra.length ? ' · ' + extra.join(' · ') : '') + '</small></span><span class="mut">›</span></button>';
  }
  function dato(ic, nom, val, sub) { return '<div class="stat"><small>' + ic + ' ' + nom + '</small><b>' + val + '</b>' + (sub ? '<small class="mut" style="display:block">' + sub + '</small>' : '') + '</div>'; }
  window.pesoAbrir = function () {
    var W = pesos(), u = W[W.length - 1], h = '<h2 style="font-size:26px;margin:0 0 4px">⚖️ Peso</h2>';
    if (u) {
      var c = cuerpo(u.date), kg = u.kg, i = imcDe(kg), ds = [];
      h += '<div class="mut small">' + (u.date === dia(0) ? 'Hoy' : 'El ' + fechaCorta(u.date)) + '</div><div class="res-big" style="font-size:44px">' + n1(kg) + ' kg</div>';
      if (i) ds.push(dato('📐', 'IMC', n1(i), imcTxt(i)));
      if (c.grasa) ds.push(dato('🟡', 'Grasa corporal', n1(c.grasa) + ' %', n1(kg * c.grasa / 100) + ' kg de grasa'));
      if (c.magra) ds.push(dato('💪', 'Masa magra', n1(c.magra) + ' kg', n1(c.magra / kg * 100) + ' % del peso'));
      else if (c.grasa) ds.push(dato('💪', 'Peso sin grasa', n1(kg * (1 - c.grasa / 100)) + ' kg'));
      if (c.agua) ds.push(dato('💧', 'Agua corporal', n1(c.agua) + ' kg', n1(c.agua / kg * 100) + ' % del peso'));
      if (c.hueso) ds.push(dato('🦴', 'Masa ósea', n1(c.hueso) + ' kg'));
      if (c.basal) ds.push(dato('🔥', 'Metabolismo basal', c.basal.toLocaleString('es-ES') + ' kcal', 'al día en reposo'));
      if (ds.length) h += '<div class="grid2" style="margin-top:10px">' + ds.join('') + '</div>';
      if (!c.grasa && !c.magra && !c.agua) h += '<div class="mut small" style="margin:8px 0">La composición corporal (grasa, músculo, agua…) aparece si tu báscula la manda a Samsung Health / Health Connect.</div>';
      if (!altura()) h += '<div class="addw" style="margin-top:10px"><div class="inp"><input id="altIn" type="number" inputmode="numeric" placeholder="Tu altura (para el IMC)"><span class="mut">cm</span></div><button class="btn sm" onclick="pesoAltura()">Guardar</button></div>';
      try { h += weightChart(W, +S.profile.target || u.kg); } catch (e) { }
    }
    h += '<div class="addw" style="margin-top:12px"><div class="inp"><input id="wIn" type="number" inputmode="decimal" placeholder="Apuntar peso de hoy"><span class="mut">kg</span></div><button class="btn sm" data-a="addW">Añadir</button></div>';
    if (estado() === 'ok' && !pesoOk()) h += '<button class="btn ghost" style="margin-top:10px" onclick="closeSheet();saludConectar()">⚖️ Conectar báscula (Health Connect)</button>';
    else if (estado() === 'ok') h += '<button class="btn ghost" style="margin-top:10px" onclick="closeSheet();saludSincronizar()">🔄 Coger ahora el peso de la báscula</button>';
    if (W.length) {
      h += '<h3 style="margin:16px 0 6px">Días anteriores</h3><div>';
      W.slice().reverse().slice(0, 60).forEach(function (w, k, arr) {
        var prev = arr[k + 1], df = prev ? Math.round((w.kg - prev.kg) * 10) / 10 : 0, c = cuerpo(w.date), info = [];
        if (c.grasa) info.push('Grasa ' + n1(c.grasa) + ' %');
        if (c.magra) info.push('Magra ' + n1(c.magra) + ' kg');
        if (c.agua) info.push('Agua ' + n1(c.agua) + ' kg');
        h += '<div class="hist"><span class="ic">⚖️</span><div style="flex:1"><b>' + n1(w.kg) + ' kg</b>' + (df ? ' <span style="color:' + (df < 0 ? 'var(--ok)' : 'var(--acc)') + ';font-weight:700;font-size:13px">' + (df > 0 ? '+' : '') + n1(df) + '</span>' : '') +
          '<small class="mut" style="display:block">' + fechaCorta(w.date) + '/' + w.date.slice(0, 4) + (info.length ? ' · ' + info.join(' · ') : '') + '</small></div></div>';
      });
      h += '</div>';
    }
    h += '<div style="height:8px"></div><button class="btn ghost" data-a="closeSheet">Cerrar</button>';
    openSheet(h);
  };
  window.pesoAltura = function () {
    var v = parseFloat((document.getElementById('altIn') || {}).value);
    if (!(v > 100 && v < 250)) { aviso('Pon tu altura en centímetros'); return; }
    S.bodyH = Math.round(v); save(); pesoAbrir();
  };
  function ponerPeso() {
    var tarjeta = stepsCard;
    stepsCard = function () { return pesoCard() + tarjeta.apply(this, arguments); };
    // al apuntar un peso a mano con la ficha abierta, refrescarla
    try { var add = A.addW; A.addW = function () { var enHoja = hojaAbierta() && !!document.querySelector('#shp #wIn'); var r = add.apply(this, arguments); if (enHoja) pesoAbrir(); return r; }; } catch (e) { }
  }

  function iniciar() {
    ponerPeso();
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
