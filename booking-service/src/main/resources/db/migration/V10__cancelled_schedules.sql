-- Departures cancelled by the operator; their bookings are cancelled and refunded.
CREATE TABLE cancelled_schedules (
  schedule_id uuid PRIMARY KEY,
  correlation_id varchar(64) NOT NULL
);
