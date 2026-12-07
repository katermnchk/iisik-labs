CREATE INDEX IF NOT EXISTS tours_direction_idx ON tours(direction_id);
CREATE INDEX IF NOT EXISTS tour_schedules_tour_idx ON tour_schedules(tour_id);
CREATE INDEX IF NOT EXISTS accommodations_schedule_idx ON accommodations(schedule_id);
CREATE INDEX IF NOT EXISTS transports_schedule_idx ON transports(schedule_id);
