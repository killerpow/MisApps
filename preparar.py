"""Copia cada app web de apps/<id>/ dentro de su app Android y le añade el puente con Android (shim.js)."""
import json, os, re, shutil

APPS = json.load(open('apps.json', encoding='utf-8'))
TAG = '<script src="shim.js"></script>'
EMBEBIDAS = {'ruta': ['regalos']}

for a in APPS:
    src = os.path.join('apps', a['id'])
    if not os.path.exists(os.path.join(src, 'index.html')):
        print('-- sin preparar:', a['id'])
        continue
    dst = os.path.join('app', 'src', a['id'], 'assets')
    shutil.rmtree(dst, ignore_errors=True)
    os.makedirs(dst)
    for name in os.listdir(src):
        p = os.path.join(src, name)
        if os.path.isdir(p):
            shutil.copytree(p, os.path.join(dst, name))
            continue
        if name.endswith('.html'):
            html = open(p, encoding='utf-8').read()
            m = re.search(r'<head[^>]*>', html, re.I)
            if m:
                html = html[:m.end()] + TAG + html[m.end():]
            else:
                html = TAG + html
            open(os.path.join(dst, name), 'w', encoding='utf-8').write(html)
        else:
            shutil.copy(p, dst)
    # Apps que incrustan otra app de la carpeta apps/ (p. ej. Ruta Comercial incluye Regalos)
    for embebida in EMBEBIDAS.get(a['id'], []):
        origen = os.path.join('apps', embebida, 'index.html')
        if os.path.exists(origen):
            html = open(origen, encoding='utf-8').read()
            m = re.search(r'<head[^>]*>', html, re.I)
            html = html[:m.end()] + TAG + html[m.end():] if m else TAG + html
            open(os.path.join(dst, embebida + '.html'), 'w', encoding='utf-8').write(html)
            print('  + incrustada:', embebida)
    print('ok:', a['id'])
