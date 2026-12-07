package by.bsuir.travel.transport;

import by.bsuir.travel.business.SeatPort;
import by.bsuir.travel.contracts.Commands.*;
import by.bsuir.travel.contracts.Identity.*;
import io.grpc.Context;

public final class RemoteSeats implements SeatPort {
  private final Reservations rpc;

  public RemoteSeats(Reservations r) {
    rpc = r;
  }

  public Reservation reserve(String id, CreateBookingInput i) {
    return rpc.reserve(new ReserveRequest(id, i));
  }

  public void release(String id) {
    // Compensation must run even when the caller's deadline is already spent.
    var detached = Context.current().fork();
    var previous = detached.attach();
    try {
      rpc.release(id);
    } finally {
      detached.detach(previous);
    }
  }
}
