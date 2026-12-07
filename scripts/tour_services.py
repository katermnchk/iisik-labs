"""Accommodation and transport mutations shared by the verification scripts."""

ADD_ACCOMMODATION = 'mutation($i:AccommodationInput!){addAccommodation(input:$i){id name}}'
ADD_TRANSPORT = 'mutation($i:TransportInput!){addTransport(input:$i){id kind}}'


def accommodation(schedule_id):
    return {'scheduleId': schedule_id, 'name': 'Учебный отель', 'address': 'Адрес учебного отеля, 1',
            'checkInAt': '2030-06-01T14:00:00Z', 'checkOutAt': '2030-06-04T10:00:00Z', 'roomType': 'STANDARD'}


def transport(schedule_id):
    return {'scheduleId': schedule_id, 'kind': 'BUS', 'carrier': 'Учебный перевозчик', 'routeNumber': 'DEMO-1',
            'departureAt': '2030-06-01T08:00:00Z', 'arrivalAt': '2030-06-01T11:00:00Z'}
