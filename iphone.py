"""Genera la versión web (para iPhone) de todas las apps en la carpeta _site.

Cada app se copia tal cual y se le añade lo que iPhone necesita para "Añadir a pantalla de inicio":
icono, nombre, color y modo pantalla completa. No toca la carpeta apps/ (así no cambian los APK).
La publica el workflow .github/workflows/iphone.yml en la rama gh-pages.
"""
import html
import json
import os
import re
import shutil

RAIZ = os.path.dirname(os.path.abspath(__file__))
SITE = os.path.join(RAIZ, '_site')

apps = json.load(open(os.path.join(RAIZ, 'apps.json'), encoding='utf-8'))
shutil.rmtree(SITE, ignore_errors=True)
os.makedirs(SITE)
open(os.path.join(SITE, '.nojekyll'), 'w').close()

lista = []
for a in apps:
    id_, nombre, color = a['id'], a['name'], a.get('color', '#1f2937')
    src = os.path.join(RAIZ, 'apps', id_)
    if not os.path.exists(os.path.join(src, 'index.html')):
        continue
    dst = os.path.join(SITE, id_)
    shutil.copytree(src, dst)

    icono = os.path.join(RAIZ, 'app', 'src', id_, 'res', 'mipmap-xxxhdpi', 'ic_launcher.png')
    propio = os.path.join(RAIZ, 'web', id_ + '.png')  # icono solo para la web
    if os.path.exists(propio):
        shutil.copy(propio, os.path.join(dst, 'icono-ios.png'))
    elif os.path.exists(icono):
        shutil.copy(icono, os.path.join(dst, 'icono-ios.png'))
    elif os.path.exists(os.path.join(src, 'icono.png')):
        shutil.copy(os.path.join(src, 'icono.png'), os.path.join(dst, 'icono-ios.png'))

    json.dump({
        'name': nombre, 'short_name': nombre, 'start_url': './', 'scope': './',
        'display': 'standalone', 'background_color': '#ffffff', 'theme_color': color,
        'icons': [{'src': 'icono-ios.png', 'sizes': '192x192', 'type': 'image/png', 'purpose': 'any'}],
    }, open(os.path.join(dst, 'manifest.webmanifest'), 'w', encoding='utf-8'), ensure_ascii=False)

    n = html.escape(nombre)
    tags = ('\n<link rel="apple-touch-icon" href="icono-ios.png">'
            '<link rel="icon" href="icono-ios.png">'
            '<link rel="manifest" href="manifest.webmanifest">'
            '<meta name="apple-mobile-web-app-capable" content="yes">'
            '<meta name="mobile-web-app-capable" content="yes">'
            f'<meta name="apple-mobile-web-app-title" content="{n}">'
            '<meta name="apple-mobile-web-app-status-bar-style" content="default">'
            f'<meta name="theme-color" content="{html.escape(color)}">\n')
    p = os.path.join(dst, 'index.html')
    s = open(p, encoding='utf-8').read()
    m = re.search(r'<head[^>]*>', s, re.I) or re.search(r'<html[^>]*>', s, re.I)
    s = s[:m.end()] + tags + s[m.end():] if m else tags + s
    open(p, 'w', encoding='utf-8').write(s)
    lista.append((id_, n, color))
    print('ok', id_)

tarjetas = '\n'.join(
    f'<a class="app" href="{i}/"><img src="{i}/icono-ios.png" alt=""><span>{n}</span></a>'
    for i, n, c in lista)

open(os.path.join(SITE, 'index.html'), 'w', encoding='utf-8').write(f'''<!DOCTYPE html>
<html lang="es"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<title>Mis Apps</title>
<style>
:root{{color-scheme:light dark;--bg:#f3f4f6;--card:#fff;--ink:#111827;--mut:#6b7280}}
@media(prefers-color-scheme:dark){{:root{{--bg:#0b0f17;--card:#161b26;--ink:#f3f4f6;--mut:#9ca3af}}}}
*{{box-sizing:border-box}}
body{{margin:0;background:var(--bg);color:var(--ink);font:16px/1.5 -apple-system,system-ui,sans-serif;padding:calc(20px + env(safe-area-inset-top)) 16px 40px}}
main{{max-width:720px;margin:0 auto}}
h1{{font-size:32px;margin:0 0 4px}}
p{{margin:0 0 14px}}.mut{{color:var(--mut)}}
.grid{{display:grid;grid-template-columns:repeat(auto-fill,minmax(96px,1fr));gap:14px;margin:22px 0}}
.app{{display:flex;flex-direction:column;align-items:center;gap:8px;text-decoration:none;color:inherit;text-align:center;font-size:13.5px;font-weight:600;line-height:1.2}}
.app img{{width:72px;height:72px;border-radius:18px;box-shadow:0 2px 8px rgba(0,0,0,.18)}}
.card{{background:var(--card);border-radius:16px;padding:16px;margin-bottom:14px}}
.card h2{{font-size:18px;margin:0 0 8px}}
ol{{margin:0;padding-left:22px}}li{{margin:6px 0}}
.aviso{{display:block;background:#dcfce7;color:#14532d;border-radius:14px;padding:12px 14px;margin-bottom:18px;text-decoration:none}}
.aviso[hidden]{{display:none}}
</style></head><body><main>
<a class="aviso" id="esAndroid" href="android/" hidden>🤖 ¿Tienes Android? <b>Descarga las apps aquí →</b></a>
<h1>Mis Apps</h1>
<p class="mut">Toca una app para abrirla. En iPhone, añádela a la pantalla de inicio para usarla como una app más.</p>
<div class="grid">
{tarjetas}
</div>
<div class="card"><h2>Instalar en iPhone</h2><ol>
<li>Abre la app que quieras <b>en Safari</b>.</li>
<li>Pulsa el botón <b>Compartir</b> (el cuadrado con la flecha hacia arriba).</li>
<li>Elige <b>Añadir a pantalla de inicio</b> y pulsa <b>Añadir</b>.</li>
</ol><p class="mut" style="margin-top:10px">Se abrirá a pantalla completa con su icono. Tus datos se guardan solo en ese iPhone; haz copias de seguridad desde la propia app.</p></div>
<div class="card"><h2>En Android</h2><p>Mejor instala la app: tiene notificaciones y widgets. <a href="android/">Ir a las descargas para Android →</a></p></div>
</main><script>if(/android/i.test(navigator.userAgent))document.getElementById('esAndroid').hidden=false</script></body></html>
''')
print('Listo:', len(lista), 'apps')

# ---------- Página de descargas para Android ----------
DESC = {
    'voleibol': 'Marcador de partidos con sets', 'regalos': 'Regalos a clientes por zonas',
    'juanmi': 'Entrenos, pasos, agua y peso', 'iptv': 'Clientes, cobros y pagos',
    'agenda': 'Tu agenda del día por horas', 'fontaneria': 'Trabajos pendientes y cobros',
    'comercialpro': 'Visitas y pedidos', 'ruta': 'Ruta de visitas, talones y pedidos',
    'pokemon': 'Tu colección de cartas', 'notas': 'Notas de trabajo con importes',
    'loteria': 'Tus décimos y sus premios', 'facturas': 'Facturas y presupuestos en PDF',
    'libros': 'Escucha tus libros en voz alta', 'garaje': 'ITV, seguro y mantenimiento',
    'dinero': 'Gastos, presupuestos y ahorro',
    'menu': 'Menú semanal y lista de la compra',
    'compra': 'Lista de la compra por supermercado',
    'altavoces': 'Rutinas y avisos en tus altavoces Alexa (con Voice Monkey)',
    'musica': 'Tus listas de Spotify: elige, busca y controla dónde suena (Premium)',
    'tele': 'Tu IPTV con portada, canales con guía, películas y series con sinopsis (Android y tele)',
    'restaurantes': 'Todas tus apps de restaurantes a un toque: ¿qué te apetece comer hoy?',
    'streaming': 'Netflix, Prime, Disney+ y todas tus apps de series y pelis a un toque',
    'estado': 'Vídeos con tus fotos y un trozo de canción para el estado de WhatsApp (solo Android)',
    'archivos': 'Explorador de archivos del móvil: carpetas, fotos, copiar, mover, ZIP, papelera y limpieza (solo Android)',
    'lectorpdf': 'Lee tus PDF: abrir, buscar, zoom, girar, imprimir y descargar (solo Android)',
    'boletos': 'Apunta tus cupones de la ONCE y mira si han tocado, con el resultado y el premio',
    'tiendas': 'Todas tus apps de tiendas a un toque: ¿qué te apetece comprar hoy?',
    'cd': 'Pasa tus CDs al móvil en FLAC o MP3 con un lector USB (solo Android)',
    'entreno': 'Temporizador de rutinas HIIT con avisos de voz, cronómetro y temporizador con alarma',
    'alarmas': 'Despertador con radio, Spotify o tus apps (solo Android)',
    'suscripciones': 'Tus suscripciones, cuándo se cobran y cuánto gastas',
    'futbol': 'Resultados, clasificación y alineaciones de Primera y Segunda',
}
APK = 'https://github.com/killerpow/MisApps/releases/latest/download/{}.apk'
os.makedirs(os.path.join(SITE, 'android'), exist_ok=True)
shutil.copy(os.path.join(RAIZ, 'web', 'lanzadortv.png'), os.path.join(SITE, 'android', 'lanzadortv.png'))
# Apps que se publican en su propio repositorio (no están en apps/)
EXTRAS = [('LanzadorTV', 'https://github.com/killerpow/LanzadorTV/releases/latest/download/LanzadorTV.apk',
           'Pantalla de inicio para la tele (Android TV): tus apps en secciones, sin anuncios')]
filas = '\n'.join(
    [f'<a class="app" href="{APK.format(i)}"><img src="../{i}/icono-ios.png" alt=""><span class="tx"><b>{n}</b>'
     f'<small>{html.escape(DESC.get(i, ""))}</small></span><span class="dl">Descargar</span></a>'
     for i, n, c in lista] +
    [f'<a class="app" href="{u}"><img src="lanzadortv.png" alt=""><span class="tx"><b>{n}</b>'
     f'<small>{html.escape(d)}</small></span><span class="dl">Descargar</span></a>'
     for n, u, d in EXTRAS])
open(os.path.join(SITE, 'android', 'index.html'), 'w', encoding='utf-8').write(f'''<!DOCTYPE html>
<html lang="es"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<title>Mis Apps para Android</title>
<meta name="theme-color" content="#15803d">
<style>
:root{{color-scheme:light dark;--bg:#f3f4f6;--card:#fff;--ink:#111827;--mut:#6b7280;--acc:#15803d;--accb:#dcfce7}}
@media(prefers-color-scheme:dark){{:root{{--bg:#0b0f17;--card:#161b26;--ink:#f3f4f6;--mut:#9ca3af;--acc:#4ade80;--accb:#123321}}}}
*{{box-sizing:border-box}}
body{{margin:0;background:var(--bg);color:var(--ink);font:16px/1.5 system-ui,-apple-system,Roboto,sans-serif;padding:calc(20px + env(safe-area-inset-top)) 16px 40px}}
main{{max-width:720px;margin:0 auto}}
h1{{font-size:32px;margin:0 0 4px}}p{{margin:0 0 14px}}.mut{{color:var(--mut)}}
.lista{{display:grid;grid-template-columns:repeat(auto-fill,minmax(300px,1fr));gap:10px;margin:22px 0}}
.app{{display:flex;align-items:center;gap:14px;background:var(--card);border-radius:18px;padding:12px;text-decoration:none;color:inherit;box-shadow:0 1px 2px rgba(0,0,0,.06)}}
.app:active{{transform:scale(.98)}}
.app img{{width:58px;height:58px;border-radius:15px;flex:none;box-shadow:0 2px 6px rgba(0,0,0,.18)}}
.tx{{flex:1;min-width:0}}.tx b{{display:block;font-size:16px}}.tx small{{display:block;color:var(--mut);font-size:13.5px;line-height:1.3}}
.dl{{flex:none;background:var(--accb);color:var(--acc);font-weight:700;font-size:14px;border-radius:99px;padding:8px 14px}}
.card{{background:var(--card);border-radius:16px;padding:16px;margin-bottom:14px}}
.card h2{{font-size:18px;margin:0 0 8px}}
ol{{margin:0;padding-left:22px}}li{{margin:6px 0}}
a.lnk{{color:var(--acc);font-weight:700}}
</style></head><body><main>
<h1>Mis Apps</h1>
<p class="mut">Para móviles Android. Toca una app para descargarla e instalarla.</p>
<div class="lista">
{filas}
</div>
<div class="card"><h2>Cómo se instala</h2><ol>
<li>Toca <b>Descargar</b> en la app que quieras y espera a que termine la descarga.</li>
<li>Abre el archivo descargado (desde la notificación o desde la carpeta Descargas).</li>
<li>Si te pide permiso para <b>instalar apps de origen desconocido</b>, pulsa <b>Ajustes</b>, activa <b>Permitir de esta fuente</b> y vuelve atrás.</li>
<li>Pulsa <b>Instalar</b>. Si Google Play Protect avisa de que no conoce la app, toca <b>Más detalles → Instalar de todas formas</b>.</li>
</ol></div>
<div class="card"><h2>Actualizar</h2><p>Descarga la app otra vez desde aquí e instálala encima. No se pierde ningún dato.</p></div>
<div class="card"><h2>¿Tienes iPhone?</h2><p>Las apps también funcionan en iPhone desde Safari. <a class="lnk" href="../">Ir a la versión para iPhone →</a></p></div>
</main></body></html>
''')
print('Página Android lista')
