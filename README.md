# Mis apps

Mis apps web convertidas en apps Android instalables. Cada carpeta de `apps/` es una app.
GitHub las compila solas y publica los APK en **Releases**:

`https://github.com/killerpow/MisApps/releases/latest/download/<app>.apk`

(voleibol, regalos, juanmi, iptv, agenda, fontaneria, comercialpro, ruta, pokemon, notas, loteria, facturas, libros, garaje, dinero, menu, compra, futbol, suscripciones, alarmas, altavoces, gestion, musica, tele, restaurantes, streaming, entreno, cd, tiendas, archivos, estado, boletos, lectorpdf)

**Widgets:** todas las apps traen un widget para la pantalla de inicio (mantén pulsado el escritorio → Widgets → busca la app). Cada app define `window.widgetDatos()` con su resumen; Android lo pinta (`Widget.java`).
