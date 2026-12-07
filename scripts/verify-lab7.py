#!/usr/bin/env python3
"""Tour completeness, roles, directions with cache eviction, retries and logs on the local stack."""
import datetime
import json
import os
import pathlib
import subprocess
import threading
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
refused('accommodation outside the departure dates rejected', 'BAD_REQUEST', ADD_ACCOMMODATION,
        {'i': accommodation(sid, '2030-07-10', '2030-07-12')}, staff)
refused('transport outside the departure dates rejected', 'BAD_REQUEST', ADD_TRANSPORT,
        {'i': transport(sid, '2030-05-20')}, staff)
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
refused('package of a sold departure is frozen', 'CONFLICT', ADD_ACCOMMODATION, {'i': accommodation(sid)}, staff)

def sql(db, query, user=None):
    return compose('exec', '-T', 'postgres', 'psql', '-v', 'ON_ERROR_STOP=1', '-U', user or db + '_app',
                   '-d', db if user else db + '_db', '-Atc', query).strip()


def log_lines(*services):
    return compose('logs', '--since', started, '--no-color', *services).splitlines()


def matching(lines, *needles):
    return [line for line in lines if all(n in line for n in needles)]


def correlation(line):
    return line.split('correlationId=')[1].split()[0]


excerpt = {}

# Registration is traced from the gateway through Auth and User to Notification.
email = f'trace-{uuid.uuid4().hex[:10]}@example.test'
ok('register new client', 'mutation($i:RegisterInput!){register(input:$i){user{id}}}',
   {'i': {'email': email, 'password': 'Lab567-Travel!', 'firstName': 'Проверка', 'lastName': 'Трассировки',
          'phone': '+375291112233'}})
cid = correlation(matching(log_lines('graphql-api'), 'graphql field=register')[-1])
wait(lambda: matching(log_lines('notification-service'), 'kafka consumed', cid), 60)
for title, service, needles in [
        ('gateway to Auth', 'graphql-api', ['http client target=auth', '/auth/register']),
        ('Auth operation', 'auth-service', ['auth operation=register status=200']),
        ('User gRPC', 'user-service', ['RegisterProfile']),
        ('UserRegistered consumed', 'notification-service', ['kafka consumed'])]:
    found = matching(log_lines(service), cid, *needles)
    check('registration trace: ' + title, bool(found), correlationId=cid)
    excerpt['trace ' + title] = found[-1]

# Participants learn about a change of their tour.
MINE = '{notifications(page:{page:0,size:100}){items{title body}}}'
booked = ok('booking for notification', BOOK,
            {'i': {'scheduleId': sid, 'travelerCount': 1, 'expectedPriceVersion': '1'}, 'k': uuid.uuid4().hex},
            client)['createBooking']['id']
wait(lambda: sql('notification', f"select count(*) from booking_recipients where booking_id='{booked}'") == '1', 60)
renamed = 'Переименованный тур ' + uuid.uuid4().hex[:8]
version = gql('query($id:ID!){tour(id:$id){version}}', {'id': tid}, staff)['data']['tour']['version']
ok('employee renames published tour', PUBLISH,
   {'i': {'id': tid, 'title': renamed, 'expectedVersion': version}}, staff)
wait(lambda: {'title': 'Изменение тура', 'body': renamed}
     in gql(MINE, token=client)['data']['notifications']['items'], 60)
check('client received TOUR_CHANGE notification', True)

# A database outage after payment must not send the event to a dead-letter topic.
payment = ok('create payment', 'mutation($i:CreatePaymentInput!,$k:String!){createPayment(input:$i,idempotencyKey:$k){id}}',
             {'i': {'bookingId': booked}, 'k': uuid.uuid4().hex}, client)['createPayment']['id']
compose('stop', 'kafka')
try:
    ok('confirm payment while Kafka is down', 'mutation($id:ID!){confirmPayment(paymentId:$id){status}}',
       {'id': payment}, staff)
    event = sql('payment', f"select id from integration_outbox where aggregate_id='{payment}'")
    sql('postgres', 'alter database booking_db allow_connections false', 'postgres')
    sql('postgres', "select pg_terminate_backend(pid) from pg_stat_activity where datname='booking_db'", 'postgres')
    compose('start', 'kafka')
    # Before the fix the third failed delivery moved the record to the DLT.
    wait(lambda: matching(log_lines('booking-service'), 'kafka failed', event, 'attempt=5 '), 150)
    check('payment event is still retried on the fifth delivery', True, eventId=event)
    excerpt['database outage retry'] = matching(log_lines('booking-service'), 'kafka failed', event)[-1]
finally:
    sql('postgres', 'alter database booking_db allow_connections true', 'postgres')
    compose('start', 'kafka')
wait(lambda: gql('query($id:ID!){booking(id:$id){status}}', {'id': booked}, client)
     .get('data', {}).get('booking', {}).get('status') == 'CONFIRMED', 150)
check('booking confirmed after the database returned', True)
check('payment event never reached the DLT', not matching(log_lines('booking-service'), 'kafka dead-letter', event))

# A confirmed hold leaves the reconciliation queue.
sql('tour', f"update rpc_reservations set created_at=now()-interval '3 minutes' where booking_id='{booked}'")
wait(lambda: sql('tour', f"select status from rpc_reservations where booking_id='{booked}'") == 'CONFIRMED', 60)
check('confirmed hold is no longer polled', True)

# A malformed event still goes to its DLT; keep the log line as evidence.
bad = {'eventId': str(uuid.uuid4()), 'eventType': 'BookingStatusChanged', 'schemaVersion': 1,
       'occurredAt': datetime.datetime.now(datetime.timezone.utc).isoformat(), 'aggregateId': str(uuid.uuid4()),
       'aggregateVersion': 1, 'correlationId': str(uuid.uuid4()), 'payload': {'malformed': True}}
subprocess.run(['docker', 'compose', 'exec', '-T', 'kafka', '/opt/kafka/bin/kafka-console-producer.sh',
                '--bootstrap-server', 'localhost:9092', '--topic', 'booking.events.v1', '--property', 'parse.key=true',
                '--property', 'key.separator=\t'], cwd=ROOT, input=bad['aggregateId'] + '\t' + json.dumps(bad) + '\n',
               text=True, check=True, capture_output=True, timeout=60)
wait(lambda: matching(log_lines('notification-service'), 'kafka dead-letter', bad['eventId']), 60)
excerpt['dead letter'] = matching(log_lines('notification-service'), 'kafka dead-letter', bad['eventId'])[-1]
check('malformed event reached the DLT', True)

# Refunds: a paid booking is cancelled by the client, then with Payment stopped, then by the operator.
STATUS = 'query($id:ID!){booking(id:$id){status payments{status}}}'
CANCEL = 'mutation($i:CancelBookingInput!,$k:String!){cancelBooking(input:$i,idempotencyKey:$k){status}}'
CAPACITY = 'query($id:ID!){tour(id:$id){schedules{id availableSeats version}}}'


def departure():
    return next(x for x in gql(CAPACITY, {'id': tid}, staff)['data']['tour']['schedules'] if x['id'] == sid)


def state(booking_id):
    return (gql(STATUS, {'id': booking_id}, client).get('data') or {}).get('booking') or {}


def book(label):
    return ok(label, BOOK, {'i': {'scheduleId': sid, 'travelerCount': 1, 'expectedPriceVersion': '1'},
                            'k': uuid.uuid4().hex}, client)['createBooking']['id']


def pay(booking_id, label):
    pid = ok(label + ': payment created',
             'mutation($i:CreatePaymentInput!,$k:String!){createPayment(input:$i,idempotencyKey:$k){id}}',
             {'i': {'bookingId': booking_id}, 'k': uuid.uuid4().hex}, client)['createPayment']['id']
    ok(label + ': payment confirmed', 'mutation($id:ID!){confirmPayment(paymentId:$id){status}}', {'id': pid}, staff)
    wait(lambda: state(booking_id).get('status') == 'CONFIRMED', 60)
    return pid


def cancel(booking_id):
    return {'i': {'bookingId': booking_id, 'reason': 'Проверка возврата'}, 'k': uuid.uuid4().hex}


def refunds(pid):
    return sql('payment', f"select count(*) from refunds where payment_id='{pid}' and status='SUCCEEDED'")


seats = departure()['availableSeats']
first = book('booking to refund')
first_payment = pay(first, 'refund')
done = ok('client cancels paid booking', CANCEL, cancel(first), client)['cancelBooking']
check('paid booking is cancelled at once', done['status'] == 'CANCELLED')
check('payment is refunded exactly once',
      state(first)['payments'] == [{'status': 'REFUNDED'}] and refunds(first_payment) == '1')
check('seats returned after refund', departure()['availableSeats'] == seats)
wait(lambda: sql('analytics', f"select count(*) from sales_facts where payment_id='{first_payment}'"
                 " and fact_type='REFUND'") == '1', 60)
check('analytics counts the refund', True)
wait(lambda: sql('notification', f"select count(*) from notifications where booking_id='{first}'"
                 " and title='Возврат выполнен'") == '1', 60)
check('client is told about the refund', True)

second = book('booking to refund during outage')
second_payment = pay(second, 'outage refund')
compose('stop', 'payment-service')
try:
    answer = ok('cancel while Payment is stopped', CANCEL, cancel(second), client)['cancelBooking']
    check('cancellation is accepted as REFUND_PENDING', answer['status'] == 'REFUND_PENDING')
    check('seats are already free', departure()['availableSeats'] == seats)
finally:
    compose('start', 'payment-service')
wait(lambda: state(second).get('status') == 'CANCELLED' and refunds(second_payment) == '1', 120)
check('refund completed after Payment returned', True)

paid = book('paid booking of cancelled departure')
paid_payment = pay(paid, 'departure')
unpaid = book('unpaid booking of cancelled departure')
started_payment = book('booking with unconfirmed payment of cancelled departure')
pending_payment = ok('unconfirmed payment created',
                     'mutation($i:CreatePaymentInput!,$k:String!){createPayment(input:$i,idempotencyKey:$k){id}}',
                     {'i': {'bookingId': started_payment}, 'k': uuid.uuid4().hex}, client)['createPayment']['id']
ok('employee cancels the departure', 'mutation($i:UpdateScheduleInput!){updateSchedule(input:$i){status}}',
   {'i': {'id': sid, 'status': 'CANCELLED', 'expectedVersion': departure()['version']}}, staff)
trace = correlation(matching(log_lines('graphql-api'), 'graphql field=updateSchedule')[-1])
wait(lambda: all(state(x).get('status') == 'CANCELLED' for x in [paid, unpaid, started_payment]), 120)
check('all bookings of the departure are cancelled', True)
check('paid one is refunded', refunds(paid_payment) == '1')
check('unconfirmed payment is closed without a refund',
      state(started_payment)['payments'] == [{'status': 'FAILED'}] and refunds(pending_payment) == '0')
refused('closed payment cannot be confirmed later', 'INVALID_STATE',
        'mutation($id:ID!){confirmPayment(paymentId:$id){status}}', {'id': pending_payment}, staff)
check('every seat is free again', departure()['availableSeats'] == 5)
check('departure cancellation is traced in Booking', bool(matching(log_lines('booking-service'), trace)),
      correlationId=trace)
excerpt['departure cancellation'] = matching(log_lines('booking-service'), trace, 'business operation')[-1]

# A request waiting for a frozen service must not block other bookings.
other = ok('departure for lock check', 'mutation($i:CreateScheduleInput!){createSchedule(input:$i){id}}',
           {'i': {'tourId': tid, 'startsAt': '2030-10-01T10:00:00Z', 'endsAt': '2030-10-04T10:00:00Z',
                  'capacity': 5, 'basePriceMinor': '50000'}}, staff)['createSchedule']['id']
ok('lock check accommodation', ADD_ACCOMMODATION, {'i': accommodation(other, '2030-10-01', '2030-10-04')}, staff)
ok('lock check transport', ADD_TRANSPORT, {'i': transport(other, '2030-10-01')}, staff)


def book_other():
    return {'i': {'scheduleId': other, 'travelerCount': 1, 'expectedPriceVersion': '1'}, 'k': uuid.uuid4().hex}


stuck = ok('booking that will wait for Payment', BOOK, book_other(), client)['createBooking']['id']
compose('pause', 'payment-service')
try:
    waiting = threading.Thread(target=lambda: gql(CANCEL, cancel(stuck), client))
    waiting.start()
    time.sleep(0.5)
    began = time.monotonic()
    ok('another booking is created meanwhile', BOOK, book_other(), client)
    elapsed = round(time.monotonic() - began, 2)
    check('it did not wait for the stuck request', elapsed < 2 and waiting.is_alive(), seconds=elapsed)
finally:
    compose('unpause', 'payment-service')
waiting.join()

# Popularity sorting degrades instead of failing when Analytics is stopped.
compose('stop', 'analytics-service')
try:
    page = ok('tours sorted by popularity without Analytics',
              '{tours(sort:{field:POPULARITY,direction:DESC},page:{page:0,size:5}){totalCount popularityAsOf}}',
              token=client)['tours']
    check('fallback reports no popularity snapshot', page['popularityAsOf'] is None)
finally:
    compose('start', 'analytics-service')
wait(ready)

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
# The gateway may keep a restarted container's old address for a few seconds.
wait(lambda: not gql('{me{id}}', token=client).get('errors'), 60)
ok('system works after recovery', '{me{id}}', token=client)

lines = log_lines('graphql-api', 'tour-service', 'booking-service', 'payment-service')
for name, needles in {
    'business operation committed': ['business operation=BookingStatusChanged', 'outcome=committed'],
    'business refusal with reason': ['rejected code=INVALID_STATE', 'reason='],
    'third gRPC attempt': ['grpc failure', 'attempt=3'],
    'refund retried while Payment is stopped': ['grpc failure', 'method=requestRefund', 'attempt=3'],
    'third Auth attempt': ['http failure target=auth', 'attempt=3'],
    'successful Auth call': ['http client target=auth', '/auth/validate'],
    'cache eviction': ['cache evict'],
    'payment creation': ['business operation=PaymentCreated'],
}.items():
    found = [line for line in lines if all(n in line for n in needles)]
    check('log contains ' + name, bool(found))
    excerpt[name] = found[-1]

OUT.mkdir(parents=True, exist_ok=True)
(OUT / 'lab7-checks.json').write_text(json.dumps(results, ensure_ascii=False, indent=2))
(OUT / 'log-excerpt.log').write_text('\n'.join(excerpt.values()) + '\n')
print('TOTAL', len(results))
