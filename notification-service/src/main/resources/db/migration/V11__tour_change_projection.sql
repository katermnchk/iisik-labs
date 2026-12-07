-- Who must be told about a departure, and how it looked last time.
CREATE TABLE booking_recipients(
  booking_id uuid PRIMARY KEY,
  user_id uuid NOT NULL,
  schedule_id uuid NOT NULL,
  active boolean NOT NULL
);
CREATE INDEX booking_recipients_schedule ON booking_recipients(schedule_id) WHERE active;
CREATE TABLE schedule_snapshots(schedule_id uuid PRIMARY KEY, signature text NOT NULL);
