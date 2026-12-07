-- A hold of a confirmed booking leaves the reconciliation queue; it can still be released.
ALTER TABLE rpc_reservations DROP CONSTRAINT rpc_reservations_status_check;
ALTER TABLE rpc_reservations ADD CHECK(status IN ('HELD','CONFIRMED','RELEASED'));
