package com.pokergame.timers;

import com.pokergame.room.ScheduledEvent;
import com.pokergame.room.ScheduledEventKey;
import com.pokergame.runtime.RoomTimers;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;

/**
 * Runs each room's timers on the {@code taskScheduler}, one per room and scheduled event key. A timer is forgotten
 * once its callback has finished.
 */
@Component
class TimerRegistry implements RoomTimers {
    private static final Logger logger = LoggerFactory.getLogger(TimerRegistry.class);

    private final TaskScheduler scheduler;

    private final Map<TimerKey, RunningTimer> timersByKey = new ConcurrentHashMap<>();

    TimerRegistry(@Qualifier("taskScheduler") TaskScheduler scheduler) {
        this.scheduler = scheduler;
    }

    /**
     * {@inheritDoc} A timer whose event is unchanged keeps running, and a time already past runs at once on a
     * scheduler thread. Not safe to run twice at the same time for the same room. The runtime only calls it while
     * holding that room's lock; calls for different rooms may run at the same time.
     */
    @Override
    public void sync(String roomId, List<ScheduledEvent> wanted, Consumer<ScheduledEvent> onFire) {
        Set<ScheduledEventKey> keysToKeep = wanted.stream().map(ScheduledEvent::key).collect(Collectors.toSet());
        for (Map.Entry<TimerKey, RunningTimer> entry : timersByKey.entrySet()) {
            TimerKey key = entry.getKey();
            if (key.roomId().equals(roomId) && !keysToKeep.contains(key.kindAndPlayer())) {
                stopTimer(entry.getValue());
            }
        }
        for (ScheduledEvent event : wanted) {
            TimerKey key = new TimerKey(roomId, event.key());
            RunningTimer current = timersByKey.get(key);
            if (current != null && current.event.equals(event)) {
                continue;
            }
            if (current != null) {
                stopTimer(current);
            }
            startTimer(new RunningTimer(key, event, onFire));
        }
    }

    @Override
    public void cancelAll() {
        for (RunningTimer timer : timersByKey.values()) {
            stopTimer(timer);
        }
    }

    private void startTimer(RunningTimer timer) {
        // Stored before it is scheduled: an overdue timer may finish, and remove itself, before schedule returns.
        timersByKey.put(timer.key, timer);
        try {
            timer.future = scheduler.schedule(timer, timer.event.at());
        } catch (TaskRejectedException e) {
            timersByKey.remove(timer.key, timer);
            logger.info("Room {}: the scheduler is shutting down and refused the {} timer", timer.key.roomId(),
                    timer.event.type());
            return;
        } catch (RuntimeException e) {
            timersByKey.remove(timer.key, timer);
            logger.error("Room {}: starting the {} timer failed", timer.key.roomId(), timer.event.type(), e);
            return;
        }
        // cancelAll may have run before there was a future to cancel.
        if (timersByKey.get(timer.key) != timer) {
            timer.future.cancel(false);
        }
    }

    // Never interrupts: a timer may be stopped from inside its own callback.
    private void stopTimer(RunningTimer timer) {
        timersByKey.remove(timer.key, timer);
        ScheduledFuture<?> future = timer.future;
        if (future != null) {
            future.cancel(false);
        }
    }

    private record TimerKey(String roomId, ScheduledEventKey kindAndPlayer) {
    }

    private final class RunningTimer implements Runnable {
        private final TimerKey key;
        private final ScheduledEvent event;
        private final Consumer<ScheduledEvent> onFire;
        // Read by cancelAll from the shutdown thread.
        private volatile ScheduledFuture<?> future;

        private RunningTimer(TimerKey key, ScheduledEvent event, Consumer<ScheduledEvent> onFire) {
            this.key = key;
            this.event = event;
            this.onFire = onFire;
        }

        @Override
        public void run() {
            try {
                onFire.accept(event);
            } catch (RuntimeException e) {
                logger.error("Room {}: the {} timer failed", key.roomId(), event.type(), e);
            } finally {
                // Only if this timer is still the one stored: a sync during the callback may have replaced it.
                timersByKey.remove(key, this);
            }
        }
    }
}
