-- Publication and booking now require accommodation and transport.
-- Complete only the seeded demonstration departures (reserved 00000000-... identifiers).
INSERT INTO accommodations (id,schedule_id,name,address,check_in_at,check_out_at,room_type)
SELECT gen_random_uuid(), s.id, 'Учебный отель', 'Адрес учебного отеля, 1',
       s.starts_at, s.ends_at, 'STANDARD'
FROM tour_schedules s
WHERE s.id::text LIKE '00000000-%'
  AND NOT EXISTS (SELECT 1 FROM accommodations a WHERE a.schedule_id = s.id);

INSERT INTO transports (id,schedule_id,kind,carrier,route_number,departure_at,arrival_at)
SELECT gen_random_uuid(), s.id, 'BUS', 'Учебный перевозчик', 'DEMO-1',
       s.starts_at, s.starts_at + interval '3 hours'
FROM tour_schedules s
WHERE s.id::text LIKE '00000000-%'
  AND NOT EXISTS (SELECT 1 FROM transports t WHERE t.schedule_id = s.id);
