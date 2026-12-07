"""Accommodation and transport mutations shared by the verification scripts."""

ADD_ACCOMMODATION = 'mutation($i:AccommodationInput!){addAccommodation(input:$i){id name}}'
ADD_TRANSPORT = 'mutation($i:TransportInput!){addTransport(input:$i){id kind}}'


def accommodation(schedule_id, first='2030-06-01', last='2030-06-04'):
    return {'scheduleId': schedule_id, 'name': 'Учебный отель', 'address': 'Адрес учебного отеля, 1',
            'checkInAt': first + 'T14:00:00Z', 'checkOutAt': last + 'T10:00:00Z', 'roomType': 'STANDARD'}


def transport(schedule_id, first='2030-06-01'):
    return {'scheduleId': schedule_id, 'kind': 'BUS', 'carrier': 'Учебный перевозчик', 'routeNumber': 'DEMO-1',
            'departureAt': first + 'T08:00:00Z', 'arrivalAt': first + 'T11:00:00Z'}
