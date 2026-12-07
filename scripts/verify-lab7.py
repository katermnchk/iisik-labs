#!/usr/bin/env python3
"""Tour completeness, roles, directions with cache eviction, retries and logs on the local stack."""
import datetime
import json
import os
import pathlib
import subprocess
import time
import urllib.request
import uuid

from tour_services import ADD_ACCOMMODATION, ADD_TRANSPORT, accommodation, transport

ROOT = pathlib.Path(__file__).resolve().parents[1]
OUT = ROOT / 'docs/evidence/lab7-final'
results = []


def gql(query, variables=None, token=None):
    headers = {'Content-Type': 'application/json'}
    if token:
        headers['Authorization'] = 'Bearer ' + token
    request = urllib.request.Request('http://127.0.0.1:8180/graphql',
                                     json.dumps({'query': query, 'variables': variables or {}}).encode(), headers)
    with urllib.request.urlopen(request, timeout=30) as response:
        return json.load(response)


def check(name, condition, **data):
    assert condition, (name, data)
    results.append(dict(check=name, ok=True, **data))
    print('PASS', name, flush=True)


def ok(name, query, variables=None, token=None):
    answer = gql(query, variables, token)
    check(name, not answer.get('errors'), **({'errors': answer['errors']} if answer.get('errors') else {}))
    return answer['data']


def refused(name, code, query, variables=None, token=None):
    answer = gql(query, variables, token)
    codes = [e.get('extensions', {}).get('code') for e in answer.get('errors', [])]
    check(name, code in codes, codes=codes)


def compose(*args):
    p = subprocess.run(['docker', 'compose', *args], cwd=ROOT, text=True, errors='replace',
                       capture_output=True, timeout=90)
    assert p.returncode == 0, p.stderr
    return p.stdout


def ready():
    for port in [8180, 8190, 8091, 8092, 8093, 8094, 8095, 8096]:
        try:
            with urllib.request.urlopen(f'http://127.0.0.1:{port}/actuator/health', timeout=2) as r:
                if json.load(r).get('status') != 'UP':
                    return False
        except OSError:
            return False
    return True


def wait(predicate, seconds=120):
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        if predicate():
            return True
        time.sleep(1)
    raise AssertionError('Condition timeout')


def login(number):
    return gql('mutation($i:AuthenticateInput!){authenticate(input:$i){accessToken}}',
               {'i': {'email': f'user{number}@example.test',
                      'password': os.environ.get('LAB_PASSWORD', 'Lab567-Travel!')}})['data']['authenticate']['accessToken']


wait(ready)
started = datetime.datetime.now(datetime.timezone.utc).isoformat()
client, staff, admin = login(1), login(3), login(4)

UPSERT = 'mutation($i:DirectionInput!){upsertDirection(input:$i){id city isActive}}'
city = 'Город ' + uuid.uuid4().hex[:8]
direction = {'country': 'Учебная страна', 'city': city, 'description': 'Проверка справочника', 'isActive': True}
refused('employee cannot manage directions', 'FORBIDDEN', UPSERT, {'i': direction}, staff)
ok('warm direction cache', '{directions{id city}}', token=client)
did = ok('admin creates direction', UPSERT, {'i': direction}, admin)['upsertDirection']['id']
listed = ok('read directions right after change', '{directions{id city}}', token=client)['directions']
check('cache was evicted: new direction is visible at once', any(d['id'] == did for d in listed))
refused('duplicate direction rejected', 'CONFLICT', UPSERT, {'i': direction}, admin)

CREATE = 'mutation($i:CreateTourInput!){createTour(input:$i){id version}}'
params = {'directionId': did, 'title': 'ЛР7 ' + uuid.uuid4().hex[:8], 'description': 'Полный сценарий', 'durationDays': 3}
refused('admin cannot create tour', 'FORBIDDEN', CREATE, {'i': params}, admin)
tid = ok('employee creates tour', CREATE, {'i': params}, staff)['createTour']['id']
sid = ok('employee creates schedule', 'mutation($i:CreateScheduleInput!){createSchedule(input:$i){id}}',
         {'i': {'tourId': tid, 'startsAt': '2030-06-01T10:00:00Z', 'endsAt': '2030-06-04T10:00:00Z',
                'capacity': 5, 'basePriceMinor': '50000'}}, staff)['createSchedule']['id']

PUBLISH = 'mutation($i:UpdateTourInput!){updateTour(input:$i){status}}'


def publication():
    version = gql('query($id:ID!){tour(id:$id){version}}', {'id': tid}, staff)['data']['tour']['version']
    return {'i': {'id': tid, 'status': 'PUBLISHED', 'expectedVersion': version}}


refused('publication without services rejected', 'INVALID_STATE', PUBLISH, publication(), staff)
refused('admin cannot add accommodation', 'FORBIDDEN', ADD_ACCOMMODATION, {'i': accommodation(sid)}, admin)
ok('employee adds accommodation', ADD_ACCOMMODATION, {'i': accommodation(sid)}, staff)
refused('publication without transport rejected', 'INVALID_STATE', PUBLISH, publication(), staff)
ok('employee adds transport', ADD_TRANSPORT, {'i': transport(sid)}, staff)
ok('complete tour is published', PUBLISH, publication(), staff)
card = ok('client reads services of the departure',
          'query($id:ID!){tour(id:$id){schedules{accommodations{name} transports{kind}}}}',
          {'id': tid}, client)['tour']['schedules'][0]
check('services are stored in PostgreSQL', len(card['accommodations']) == 1 and len(card['transports']) == 1)

BOOK = 'mutation($i:CreateBookingInput!,$k:String!){createBooking(input:$i,idempotencyKey:$k){id status}}'
bare = ok('second departure without services', 'mutation($i:CreateScheduleInput!){createSchedule(input:$i){id}}',
          {'i': {'tourId': tid, 'startsAt': '2030-08-01T10:00:00Z', 'endsAt': '2030-08-04T10:00:00Z',
                 'capacity': 5, 'basePriceMinor': '50000'}}, staff)['createSchedule']['id']
refused('departure without services cannot be booked', 'INVALID_STATE', BOOK,
        {'i': {'scheduleId': bare, 'travelerCount': 1, 'expectedPriceVersion': '1'}, 'k': uuid.uuid4().hex}, client)
ok('complete departure is booked', BOOK,
   {'i': {'scheduleId': sid, 'travelerCount': 1, 'expectedPriceVersion': '1'}, 'k': uuid.uuid4().hex}, client)

# Both retry paths against stopped dependencies.
compose('stop', 'tour-service')
try:
    refused('Tour outage gives a bounded controlled error', 'SERVICE_UNAVAILABLE',
            '{tours(page:{page:0,size:1}){totalCount}}', token=client)
finally:
    compose('start', 'tour-service')
compose('stop', 'auth-service')
try:
    refused('Auth outage gives a bounded controlled error', 'SERVICE_UNAVAILABLE', '{me{id}}', token=client)
finally:
    compose('start', 'auth-service')
wait(ready)
ok('system works after recovery', '{me{id}}', token=client)

logs = compose('logs', '--since', started, '--no-color', 'graphql-api', 'tour-service', 'booking-service')
lines = logs.splitlines()
excerpt = {}
for name, needles in {
    'business operation committed': ['business operation=BookingStatusChanged', 'outcome=committed'],
    'business refusal with reason': ['rejected code=INVALID_STATE', 'reason='],
    'third gRPC attempt': ['grpc failure', 'attempt=3'],
    'third Auth attempt': ['http failure target=auth', 'attempt=3'],
    'successful Auth call': ['http client target=auth', '/auth/validate'],
    'cache eviction': ['cache evict'],
}.items():
    found = [line for line in lines if all(n in line for n in needles)]
    check('log contains ' + name, bool(found))
    excerpt[name] = found[-1]

OUT.mkdir(parents=True, exist_ok=True)
(OUT / 'lab7-checks.json').write_text(json.dumps(results, ensure_ascii=False, indent=2))
(OUT / 'log-excerpt.log').write_text('\n'.join(excerpt.values()) + '\n')
print('TOTAL', len(results))
