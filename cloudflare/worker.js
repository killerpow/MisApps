// Servidor rápido para Mi Fútbol (versión iPhone).
// Pide los datos a ESPN en el momento y deja que la página de iPhone los lea.
// Solo deja pasar datos de Primera y Segunda (no sirve para nada más).
export default {
  async fetch(req) {
    const cors = { 'Access-Control-Allow-Origin': '*', 'Access-Control-Allow-Methods': 'GET' };
    if (req.method === 'OPTIONS') return new Response(null, { headers: cors });
    const u = new URL(req.url);
    if (req.method !== 'GET' || !/^\/apis\/(site\/)?v2\/sports\/soccer\/[a-z0-9._]+\//.test(u.pathname))
      return new Response('Mi Fútbol: no permitido', { status: 403, headers: cors });
    const vivo = /summary|scoreboard|schedule/.test(u.pathname);
    const r = await fetch('https://site.api.espn.com' + u.pathname + u.search, {
      headers: { Accept: 'application/json' },
      cf: { cacheTtl: vivo ? 30 : 300, cacheEverything: true },
    });
    return new Response(r.body, {
      status: r.status,
      headers: { ...cors, 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' },
    });
  },
};
