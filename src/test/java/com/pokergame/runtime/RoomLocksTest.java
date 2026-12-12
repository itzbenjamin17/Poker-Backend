package com.pokergame.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pokergame.runtime.RoomLocks.RoomLease;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Unit tests for {@link RoomLocks}. */
@Tag("unit")
class RoomLocksTest {

    private static final String ROOM_A = "room-A";
    private static final String ROOM_B = "room-B";

    private final RoomLocks roomLocks = new RoomLocks();

    @Test
    void givenRoomHeld_whenAnotherThreadAcquiresIt_thenItWaitsUntilTheLeaseCloses() throws Exception {
        AtomicBoolean entered = new AtomicBoolean(false);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<?> waiter;
            try (RoomLease _ = roomLocks.acquire(ROOM_A)) {
                waiter = pool.submit(() -> {
                    try (RoomLease _ = roomLocks.acquire(ROOM_A)) {
                        entered.set(true);
                    }
                });
                awaitReservations(ROOM_A, 2);
                assertThat(entered).isFalse();
            }
            waiter.get(2, TimeUnit.SECONDS);
            assertThat(entered).isTrue();
        } finally {
            shutDown(pool);
        }
    }

    @Test
    void givenLeaseOpen_whenItCloses_thenTheRoomsLockEntryIsRemoved() {
        RoomLease lease = roomLocks.acquire(ROOM_A);
        assertThat(roomLocks.countReservations(ROOM_A)).isEqualTo(1);
        assertThat(roomLocks.countRoomEntries()).isEqualTo(1);

        lease.close();

        assertThat(roomLocks.countReservations(ROOM_A)).isZero();
        assertThat(roomLocks.countRoomEntries()).isZero();
    }

    @Test
    void givenRoomHeld_whenTheSameThreadAcquiresItAgain_thenItJoinsTheHeldLockWithoutDeadlocking() {
        try (RoomLease _ = roomLocks.acquire(ROOM_A)) {
            try (RoomLease _ = roomLocks.acquire(ROOM_A)) {
                assertThat(roomLocks.countReservations(ROOM_A)).isEqualTo(2);
            }
            assertThat(roomLocks.countReservations(ROOM_A)).isEqualTo(1);
        }
        assertThat(roomLocks.countRoomEntries()).isZero();
    }

    @Test
    void givenRoomHeld_whenTheSameThreadAcquiresAnotherRoom_thenIllegalStateNamingBothRooms() {
        try (RoomLease _ = roomLocks.acquire(ROOM_A)) {
            assertThatThrownBy(() -> roomLocks.acquire(ROOM_B))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining(ROOM_A)
                    .hasMessageContaining(ROOM_B);

            assertThat(roomLocks.countReservations(ROOM_B)).isZero();
        }
    }

    @Test
    void givenTheFirstRoomReleased_whenTheSameThreadAcquiresAnotherRoom_thenItIsAcquired() {
        roomLocks.acquire(ROOM_A).close();

        try (RoomLease _ = roomLocks.acquire(ROOM_B)) {
            assertThat(roomLocks.countReservations(ROOM_B)).isEqualTo(1);
        }
    }

    @Test
    void givenAnExceptionInsideTheLease_whenItPropagates_thenTheRoomLockIsReleased() {
        RuntimeException error = new IllegalStateException("Simulated business error");

        assertThatThrownBy(() -> {
            try (RoomLease _ = roomLocks.acquire(ROOM_A)) {
                throw error;
            }
        }).isSameAs(error);

        assertThat(roomLocks.countReservations(ROOM_A)).isZero();
        assertThat(roomLocks.countRoomEntries()).isZero();
    }

    @Test
    void givenAnExceptionInsideTheLease_whenItPropagates_thenTheThreadMayAcquireAnotherRoom() {
        assertThatThrownBy(() -> {
            try (RoomLease _ = roomLocks.acquire(ROOM_A)) {
                throw new IllegalStateException("Simulated business error");
            }
        }).isInstanceOf(IllegalStateException.class);

        assertThatCode(() -> roomLocks.acquire(ROOM_B).close()).doesNotThrowAnyException();
    }

    @Test
    void givenClosedLease_whenClosingItAgain_thenNothingChanges() {
        RoomLease lease = roomLocks.acquire(ROOM_A);
        lease.close();

        assertThatCode(lease::close).doesNotThrowAnyException();

        assertThat(roomLocks.countReservations(ROOM_A)).isZero();
        assertThat(roomLocks.countRoomEntries()).isZero();
    }

    @Test
    void givenInnerLeaseClosedTwice_whenTheOuterLeaseIsStillOpen_thenTheRoomStaysHeldAndOtherRoomsAreRefused() {
        try (RoomLease _ = roomLocks.acquire(ROOM_A)) {
            RoomLease inner = roomLocks.acquire(ROOM_A);

            inner.close();
            assertThatCode(inner::close).doesNotThrowAnyException();

            assertThat(roomLocks.countReservations(ROOM_A)).isEqualTo(1);
            assertThatThrownBy(() -> roomLocks.acquire(ROOM_B)).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void givenNestedLeasesBothClosedTwice_whenTheSameThreadAcquiresAnotherRoom_thenItIsAcquired() {
        RoomLease outer = roomLocks.acquire(ROOM_A);
        RoomLease inner = roomLocks.acquire(ROOM_A);
        inner.close();
        inner.close();
        outer.close();
        assertThatCode(outer::close).doesNotThrowAnyException();

        try (RoomLease _ = roomLocks.acquire(ROOM_B)) {
            assertThat(roomLocks.countReservations(ROOM_A)).isZero();
            assertThat(roomLocks.countReservations(ROOM_B)).isEqualTo(1);
        }
    }

    @Test
    void givenLeaseOfAnotherThread_whenClosingIt_thenIllegalMonitorState() throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (RoomLease lease = roomLocks.acquire(ROOM_A)) {
            Future<?> close = pool.submit(lease::close);

            assertThatThrownBy(() -> close.get(2, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(IllegalMonitorStateException.class);
        } finally {
            shutDown(pool);
        }
    }

    @Test
    void givenAFailedCloseFromAnotherThread_whenTheOwnerGoesOn_thenItStillHoldsTheRoom() throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (RoomLease lease = roomLocks.acquire(ROOM_A)) {
            pool.submit(() -> closeExpectingRefusal(lease)).get(2, TimeUnit.SECONDS);

            assertThat(roomLocks.countReservations(ROOM_A)).isEqualTo(1);
            assertThatThrownBy(() -> roomLocks.acquire(ROOM_B)).isInstanceOf(IllegalStateException.class);
        } finally {
            shutDown(pool);
        }
        assertThat(roomLocks.countRoomEntries()).isZero();
    }

    @Test
    void givenAThreadHoldingAnotherRoom_whenItFailsToCloseSomeoneElsesLease_thenItStillHoldsItsOwnRoom()
            throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (RoomLease leaseA = roomLocks.acquire(ROOM_A)) {
            String refusal = pool.submit(() -> {
                try (RoomLease _ = roomLocks.acquire(ROOM_B)) {
                    closeExpectingRefusal(leaseA);
                    assertThat(roomLocks.countReservations(ROOM_B)).isEqualTo(1);
                    try {
                        roomLocks.acquire("room-C");
                        return "no refusal";
                    } catch (IllegalStateException e) {
                        return e.getMessage();
                    }
                }
            }).get(2, TimeUnit.SECONDS);

            assertThat(refusal).contains(ROOM_B);
            assertThat(roomLocks.countReservations(ROOM_B)).isZero();
        } finally {
            shutDown(pool);
        }
    }

    @Test
    void givenNullRoomId_whenAcquiring_thenNullPointerException() {
        assertThatThrownBy(() -> roomLocks.acquire(null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void givenAWaiterQueued_whenTheHolderReleases_thenTheWaiterTakesOverAndTheEntryStaysUntilItReleases()
            throws Exception {
        CountDownLatch waiterAcquired = new CountDownLatch(1);
        CountDownLatch releaseWaiter = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Void> waiter;
            try (RoomLease _ = roomLocks.acquire(ROOM_A)) {
                waiter = pool.submit(() -> {
                    try (RoomLease _ = roomLocks.acquire(ROOM_A)) {
                        waiterAcquired.countDown();
                        releaseWaiter.await(5, TimeUnit.SECONDS);
                    }
                    return null;
                });
                awaitReservations(ROOM_A, 2);
            }

            assertThat(waiterAcquired.await(2, TimeUnit.SECONDS)).isTrue();
            assertThat(roomLocks.countReservations(ROOM_A)).isEqualTo(1);

            releaseWaiter.countDown();
            waiter.get(2, TimeUnit.SECONDS);
            assertThat(roomLocks.countReservations(ROOM_A)).isZero();
            assertThat(roomLocks.countRoomEntries()).isZero();
        } finally {
            releaseWaiter.countDown();
            shutDown(pool);
        }
    }

    @Test
    void givenAWaiterQueued_whenTheHolderFinishesItsChanges_thenTheWaiterSeesAllOfThem() throws Exception {
        List<String> steps = new ArrayList<>();
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<List<String>> waiterSnapshot;
            try (RoomLease _ = roomLocks.acquire(ROOM_A)) {
                steps.add("step-1");
                waiterSnapshot = executor.submit(() -> {
                    try (RoomLease _ = roomLocks.acquire(ROOM_A)) {
                        return List.copyOf(steps);
                    }
                });
                awaitReservations(ROOM_A, 2);
                steps.add("step-2");
            }

            assertThat(waiterSnapshot.get(2, TimeUnit.SECONDS)).containsExactly("step-1", "step-2");
        } finally {
            shutDown(executor);
        }

        assertThat(roomLocks.countRoomEntries()).isZero();
    }

    @Test
    void givenManyThreadsOnOneRoom_whenEachAcquiresRepeatedly_thenOnlyOneRunsAtATime() throws Exception {
        int threadCount = 8;
        int iterationsPerThread = 25;

        CyclicBarrier barrier = new CyclicBarrier(threadCount);
        AtomicInteger activeExecutions = new AtomicInteger(0);
        AtomicInteger maxObservedConcurrency = new AtomicInteger(0);
        AtomicInteger totalExecutions = new AtomicInteger(0);

        ExecutorService executor = Executors.newCachedThreadPool();
        try {
            List<Future<Void>> futures = new ArrayList<>();
            for (int i = 0; i < threadCount; i++) {
                futures.add(executor.submit(() -> {
                    barrier.await(5, TimeUnit.SECONDS);
                    for (int iter = 0; iter < iterationsPerThread; iter++) {
                        try (RoomLease _ = roomLocks.acquire(ROOM_A)) {
                            int current = activeExecutions.incrementAndGet();
                            maxObservedConcurrency.updateAndGet(max -> Math.max(max, current));
                            assertThat(current).isEqualTo(1);
                            totalExecutions.incrementAndGet();
                            activeExecutions.decrementAndGet();
                        }
                    }
                    return null;
                }));
            }

            for (Future<Void> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }
        } finally {
            shutDown(executor);
        }

        assertThat(totalExecutions.get()).isEqualTo(threadCount * iterationsPerThread);
        assertThat(maxObservedConcurrency.get()).isEqualTo(1);
        assertThat(roomLocks.countReservations(ROOM_A)).isZero();
        assertThat(roomLocks.countRoomEntries()).isZero();
    }

    @Test
    void givenRoomAHeld_whenAnotherThreadAcquiresRoomB_thenItDoesNotWait() throws Exception {
        CountDownLatch roomAEntered = new CountDownLatch(1);
        CountDownLatch releaseRoomA = new CountDownLatch(1);
        AtomicBoolean roomAFinished = new AtomicBoolean(false);

        ExecutorService executor = Executors.newCachedThreadPool();
        try {
            Future<Void> taskA = executor.submit(() -> {
                try (RoomLease _ = roomLocks.acquire(ROOM_A)) {
                    roomAEntered.countDown();
                    releaseRoomA.await(5, TimeUnit.SECONDS);
                }
                roomAFinished.set(true);
                return null;
            });
            assertThat(roomAEntered.await(2, TimeUnit.SECONDS)).isTrue();

            Future<String> taskB = executor.submit(() -> {
                try (RoomLease _ = roomLocks.acquire(ROOM_B)) {
                    return "room-B-done";
                }
            });

            assertThat(taskB.get(2, TimeUnit.SECONDS)).isEqualTo("room-B-done");
            assertThat(roomAFinished.get()).isFalse();

            releaseRoomA.countDown();
            taskA.get(2, TimeUnit.SECONDS);
        } finally {
            releaseRoomA.countDown();
            shutDown(executor);
        }

        assertThat(roomLocks.countRoomEntries()).isZero();
    }

    private static void closeExpectingRefusal(RoomLease lease) {
        assertThatThrownBy(lease::close).isInstanceOf(IllegalMonitorStateException.class);
    }

    // Waits until a thread queued on the room shows up as a reservation.
    private void awaitReservations(String roomId, int count) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (roomLocks.countReservations(roomId) < count) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("Fewer than " + count + " reservations on " + roomId + ".");
            }
            Thread.onSpinWait();
        }
    }

    private static void shutDown(ExecutorService pool) throws InterruptedException {
        pool.shutdownNow();
        pool.awaitTermination(2, TimeUnit.SECONDS);
    }
}
