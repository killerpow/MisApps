"""Descarga los datos de fútbol (Primera y Segunda) para la versión web de Mi Fútbol.

En iPhone el navegador no deja leer los datos de ESPN directamente desde la página,
así que GitHub los descarga cada 30 minutos y los deja en _site/futbol/datos/.
Se guardan recortados (solo lo que usa la app) con la misma forma que los originales.
"""
import json, os, sys, time, urllib.request
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone

BASE = 'https://site.api.espn.com/apis/'
LIGAS = ['esp.1', 'esp.2']
TABLAS = ['esp.1', 'esp.2', 'uefa.champions', 'uefa.europa', 'uefa.europa.conf']
DEST = os.path.join(os.path.dirname(os.path.abspath(__file__)), '_site', 'futbol', 'datos')
AHORA = time.time()


def get(url, intentos=3):
    for i in range(intentos):
        try:
            req = urllib.request.Request(url, headers={'Accept': 'application/json', 'User-Agent': 'Mozilla/5.0'})
            with urllib.request.urlopen(req, timeout=30) as r:
                return json.loads(r.read().decode('utf-8'))
        except Exception as e:
            if i == intentos - 1:
                print('  fallo', url, e, file=sys.stderr)
                return None
            time.sleep(2 * (i + 1))


def guardar(nombre, datos):
    with open(os.path.join(DEST, nombre), 'w', encoding='utf-8') as f:
        json.dump(datos, f, ensure_ascii=False, separators=(',', ':'))


def equipo(t):
    t = t or {}
    logos = t.get('logos') or []
    return {k: t.get(k) for k in ('id', 'displayName', 'shortDisplayName', 'abbreviation', 'color', 'alternateColor') if t.get(k) is not None} | \
        ({'logos': [{'href': logos[0].get('href')}]} if logos else ({'logo': t['logo']} if t.get('logo') else {}))


def rec_teams(j):
    ts = (((j.get('sports') or [{}])[0].get('leagues') or [{}])[0].get('teams')) or []
    return {'sports': [{'leagues': [{'teams': [{'team': equipo(x.get('team'))} for x in ts]}]}]}


def rec_tabla(j):
    ch = (j.get('children') or [j])[0]
    en = []
    for e in (ch.get('standings') or {}).get('entries') or []:
        n = {'team': equipo(e.get('team')), 'stats': [{'name': s.get('name'), 'value': s.get('value')} for s in e.get('stats') or [] if s.get('name')]}
        if e.get('note'):
            n['note'] = {'color': e['note'].get('color'), 'description': e['note'].get('description')}
        en.append(n)
    return {'children': [{'name': ch.get('name', ''), 'standings': {'entries': en}}]}


def rec_eventos(j):
    out = []
    for ev in j.get('events') or []:
        co = (ev.get('competitions') or [{}])[0]
        st = (co.get('status') or ev.get('status') or {}).get('type') or {}
        cs = []
        for c in co.get('competitors') or []:
            s = c.get('score')
            if isinstance(s, dict):
                s = {'displayValue': s.get('displayValue'), 'value': s.get('value')}
            cs.append({'homeAway': c.get('homeAway'), 'team': equipo(c.get('team')), 'score': s, 'shootoutScore': c.get('shootoutScore')})
        lgo = ev.get('league') or {}
        out.append({'id': ev.get('id'), 'date': ev.get('date'), 'league': {'slug': lgo.get('slug'), 'name': lgo.get('name'), 'shortName': lgo.get('shortName')},
                    'altGameNote': co.get('altGameNote') or ev.get('altGameNote'), 'season': {'slug': (ev.get('season') or {}).get('slug')},
                    'competitions': [{'venue': {'fullName': (co.get('venue') or {}).get('fullName')},
                                      'status': {'type': {k: st.get(k) for k in ('state', 'completed', 'shortDetail', 'detail', 'name')}},
                                      'competitors': cs}]})
    return {'events': out}


def rec_resumen(j):
    hc = ((j.get('header') or {}).get('competitions') or [{}])[0]
    st = (hc.get('status') or {}).get('type') or {}
    gi = j.get('gameInfo') or {}
    ros = []
    for r in j.get('rosters') or []:
        jug = []
        for x in r.get('roster') or []:
            a = x.get('athlete') or {}
            p = {'starter': x.get('starter'), 'jersey': x.get('jersey'), 'formationPlace': x.get('formationPlace'),
                 'subbedIn': x.get('subbedIn'), 'subbedOut': x.get('subbedOut'),
                 'athlete': {k: a.get(k) for k in ('id', 'displayName', 'shortName', 'lastName')},
                 'position': {'abbreviation': (x.get('position') or {}).get('abbreviation')},
                 'plays': [{'clock': {'displayValue': (pl.get('clock') or {}).get('displayValue')}, **{k: pl.get(k) for k in ('scoringPlay', 'ownGoal', 'penaltyKick', 'yellowCard', 'redCard', 'substitution') if pl.get(k)}} for pl in x.get('plays') or []]}
            f = ((x.get('subbedInFor') or {}).get('athlete')) or None
            if f:
                p['subbedInFor'] = {'athlete': {'shortName': f.get('shortName'), 'displayName': f.get('displayName')}}
            jug.append(p)
        ros.append({'homeAway': r.get('homeAway'), 'formation': r.get('formation'), 'team': equipo(r.get('team')), 'roster': jug})
    ke = [{'type': {'text': (k.get('type') or {}).get('text')}, 'clock': {'displayValue': (k.get('clock') or {}).get('displayValue')},
           'team': {'id': (k.get('team') or {}).get('id')}, 'scoringPlay': k.get('scoringPlay'),
           'participants': [{'athlete': {'shortName': (p.get('athlete') or {}).get('shortName'), 'displayName': (p.get('athlete') or {}).get('displayName')}} for p in k.get('participants') or []]}
          for k in j.get('keyEvents') or []]
    return {'header': {'competitions': [{'status': {'type': {k: st.get(k) for k in ('state', 'completed', 'shortDetail', 'detail', 'name')}},
                                         'competitors': [{'homeAway': c.get('homeAway'), 'score': c.get('score')} for c in hc.get('competitors') or []]}]},
            'gameInfo': {'venue': {'fullName': (gi.get('venue') or {}).get('fullName')}, 'attendance': gi.get('attendance'),
                         'officials': [{'displayName': o.get('displayName'), 'order': o.get('order'), 'position': {'name': (o.get('position') or {}).get('name')}} for o in gi.get('officials') or []]},
            'rosters': ros, 'keyEvents': ke}


def fecha(s):
    try:
        return datetime.strptime(s, '%Y-%m-%dT%H:%MZ').replace(tzinfo=timezone.utc).timestamp()
    except Exception:
        try:
            return datetime.fromisoformat(s.replace('Z', '+00:00')).timestamp()
        except Exception:
            return 0


def main():
    os.makedirs(DEST, exist_ok=True)
    trabajos = {}  # nombre -> (url, recorte)
    equipos = {}
    for lg in LIGAS:
        j = get(BASE + f'site/v2/sports/soccer/{lg}/teams')
        if not j:
            continue
        t = rec_teams(j)
        guardar(f'teams_{lg}.json', t)
        equipos[lg] = [x['team']['id'] for x in t['sports'][0]['leagues'][0]['teams']]
        for tid in equipos[lg]:
            # calendario con todas las competiciones (liga, Copa, Champions...)
            u = BASE + f'site/v2/sports/soccer/all/teams/{tid}/schedule'
            trabajos[f'sched_all_{tid}.json'] = (u, rec_eventos)
            trabajos[f'fix_all_{tid}.json'] = (u + '?fixture=true', rec_eventos)
    for lg in TABLAS:
        trabajos[f'standings_{lg}.json'] = (BASE + f'v2/sports/soccer/{lg}/standings', rec_tabla)

    def hacer(item):
        nombre, (url, rec) = item
        j = get(url)
        if j is None:
            return nombre, None
        d = rec(j)
        guardar(nombre, d)
        return nombre, d

    with ThreadPoolExecutor(8) as ex:
        res = dict(ex.map(hacer, trabajos.items()))

    # partidos de los que guardar la ficha (alineaciones): jugados en las últimas 3 semanas y los de los próximos 3 días
    partidos = {}
    for nombre, d in res.items():
        if not d or not nombre.startswith(('sched_', 'fix_')):
            continue
        for ev in d['events']:
            ts = fecha(ev.get('date') or '')
            lg = (ev.get('league') or {}).get('slug') or 'esp.1'
            if AHORA - 21 * 86400 < ts < AHORA + 3 * 86400:
                partidos[ev['id']] = lg

    def ficha(item):
        eid, lg = item
        j = get(BASE + f'site/v2/sports/soccer/{lg}/summary?event={eid}')
        if j:
            guardar(f'sum_{eid}.json', rec_resumen(j))
            return eid
    with ThreadPoolExecutor(8) as ex:
        hechos = [x for x in ex.map(ficha, partidos.items()) if x]

    guardar('indice.json', {'actualizado': int(AHORA * 1000), 'fichas': sorted(hechos)})
    print(f'Mi Fútbol: {len([r for r in res.values() if r])} archivos y {len(hechos)} fichas de partido')


if __name__ == '__main__':
    main()
