/* Botón atrás de Android en Juanmi Booster: cierra ventanas, sale del entreno (preguntando) o vuelve a Inicio */
window.atrasApp = function () {
  try {
    var vis = function (sel) { var e = document.querySelector(sel); return e && e.getBoundingClientRect().width > 0 ? e : null; };
    var sh = document.getElementById('syncHoja');
    if (sh && sh.style.display !== 'none') { syncCerrar(); return true; }
    var hoja = document.getElementById('sh');
    if (hoja && hoja.classList.contains('on')) { A.closeSheet(); return true; }
    var b = vis('#wo.on [data-a=askQuit]') || vis('#wo.on [data-a=closeW]') || vis('[data-a=spinClose]');
    if (b) { b.click(); return true; }
    if (typeof tab !== 'undefined' && tab !== 'home') { A.tab('home'); return true; }
  } catch (e) { }
  return false;
};
