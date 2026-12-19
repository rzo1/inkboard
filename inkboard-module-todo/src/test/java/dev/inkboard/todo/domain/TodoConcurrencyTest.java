package dev.inkboard.todo.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.RepeatedTest;

/**
 * Many threads reorder, edit, check off and reassign the same items at the same time against a
 * repository without transactions and without row locks (harsher than production, where each
 * operation is one JTA transaction with locked rows). Operations may fail with
 * {@link TodoConflictException}; the invariants must hold regardless:
 * <ul>
 *   <li>no item is lost, duplicated or resurrected; every item is in exactly one list;</li>
 *   <li>every list has a total, deterministic order and stays movable afterwards (positions stay
 *       positive);</li>
 *   <li>no successful edit is silently overwritten by a stale write (lost update).</li>
 * </ul>
 */
class TodoConcurrencyTest {

    private static final PersonRef ANNA = PersonRef.person(1);
    private static final PersonRef BEN = PersonRef.person(2);
    private static final List<PersonRef> OWNERS = List.of(ANNA, BEN, PersonRef.SHARED);
    private static final int ITEMS = 12;
    private static final int THREADS = 8;
    private static final int OPS_PER_THREAD = 400;

    private record Edit(String title, long version) {
    }

    @RepeatedTest(3)
    void concurrentOperationsNeverCorruptTheLists() throws Exception {
        InMemoryTodoRepository repo = new InMemoryTodoRepository();
        TodoService service = new TodoService(repo, Clock.fixed(Instant.parse("2026-12-09T16:30:00Z"), ZoneOffset.UTC));
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < ITEMS; i++) {
            ids.add(service.create(OWNERS.get(i % OWNERS.size()), TodoContent.of("item " + i)).id());
        }

        Map<Long, List<Edit>> successfulEdits = new ConcurrentHashMap<>();
        AtomicInteger conflicts = new AtomicInteger();
        AtomicInteger succeeded = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        List<Future<?>> futures = new ArrayList<>();
        for (int t = 0; t < THREADS; t++) {
            int threadNo = t;
            futures.add(pool.submit(() -> {
                Random random = new Random(threadNo * 7919L);
                start.await();
                for (int op = 0; op < OPS_PER_THREAD; op++) {
                    long id = ids.get(random.nextInt(ids.size()));
                    long anchor = ids.get(random.nextInt(ids.size()));
                    try {
                        switch (random.nextInt(8)) {
                            case 0 -> service.move(id, service.get(id).version(), TodoMove.top());
                            case 1 -> service.move(id, service.get(id).version(), TodoMove.bottom());
                            case 2 -> {
                                if (anchor != id) {
                                    service.move(id, service.get(id).version(), TodoMove.after(anchor));
                                }
                            }
                            case 3 -> {
                                if (anchor != id) {
                                    service.move(id, service.get(id).version(), TodoMove.before(anchor));
                                }
                            }
                            case 4 -> {
                                String title = "t" + threadNo + "-" + op;
                                TodoItem edited = service.edit(id, service.get(id).version(), TodoContent.of(title));
                                successfulEdits.computeIfAbsent(id, k -> new ArrayList<>());
                                synchronized (successfulEdits.get(id)) {
                                    successfulEdits.get(id).add(new Edit(title, edited.version()));
                                }
                            }
                            case 5 -> service.checkOff(id, service.get(id).version());
                            case 6 -> service.uncheck(id, service.get(id).version());
                            default -> service.reassign(id, service.get(id).version(), OWNERS.get(random.nextInt(OWNERS.size())));
                        }
                        succeeded.incrementAndGet();
                    } catch (TodoConflictException expected) {
                        conflicts.incrementAndGet();
                    }
                }
                return null;
            }));
        }
        start.countDown();
        for (Future<?> f : futures) {
            f.get(60, TimeUnit.SECONDS);
        }
        pool.shutdown();

        // no lost, duplicated or resurrected items
        List<TodoItem> all = repo.findAll();
        assertThat(all).extracting(TodoItem::id).containsExactlyInAnyOrderElementsOf(ids);
        int inLists = 0;
        for (PersonRef owner : OWNERS) {
            inLists += service.list(owner).size();
        }
        assertThat(inLists).isEqualTo(ITEMS);

        // no lost update: each item's title is the one written by its last successful edit
        Map<Long, TodoItem> byId = new HashMap<>();
        all.forEach(i -> byId.put(i.id(), i));
        successfulEdits.forEach((id, edits) -> {
            Edit last = edits.stream().max((x, y) -> Long.compare(x.version(), y.version())).orElseThrow();
            assertThat(byId.get(id).title()).as("item %d", id).isEqualTo(last.title());
        });

        // every list has a total order and one more move normalizes it at the latest at the next renumber
        for (PersonRef owner : OWNERS) {
            List<TodoItem> list = service.list(owner);
            assertThat(list).isSortedAccordingTo(TodoItem.LIST_ORDER);
            if (list.size() > 1) {
                service.move(list.getFirst().id(), service.get(list.getFirst().id()).version(), TodoMove.after(list.get(1).id()));
                service.move(list.getFirst().id(), service.get(list.getFirst().id()).version(), TodoMove.top()); // restore the previous order
                List<TodoItem> after = service.list(owner);
                assertThat(after).extracting(TodoItem::id).containsExactlyElementsOf(list.stream().map(TodoItem::id).toList());
                assertThat(after).allMatch(i -> i.position() > 0);
            }
        }
        assertThat(succeeded.get()).isPositive();
    }
}
