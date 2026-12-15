package org.appdevforall.k2go.redesign;

import static org.junit.Assert.assertEquals;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.Test;

/** K2GO-647: rows at their place are not moved, so they keep the accessibility focus. */
public class ChildOrderTest {

    /** A parent that counts the moves. */
    private static final class Parent implements ChildOrder.Children<String> {
        final List<String> list = new ArrayList<>();
        int moves;

        Parent(String... children) {
            list.addAll(Arrays.asList(children));
        }

        @Override public int size() { return list.size(); }
        @Override public String get(int index) { return list.get(index); }
        @Override public void remove(String child) { if (list.remove(child)) moves++; }
        @Override public void add(int index, String child) { list.add(index, child); moves++; }
        @Override public void removeAt(int index) { list.remove(index); moves++; }
    }

    @Test
    public void sameRowsMoveNothing() {
        Parent p = new Parent("maps", "mod:calibreweb", "zim");
        ChildOrder.sync(p, Arrays.asList("maps", "mod:calibreweb", "zim"));
        assertEquals(Arrays.asList("maps", "mod:calibreweb", "zim"), p.list);
        assertEquals(0, p.moves);
    }

    @Test
    public void emptyParentGetsAllRows() {
        Parent p = new Parent();
        ChildOrder.sync(p, Arrays.asList("a", "b"));
        assertEquals(Arrays.asList("a", "b"), p.list);
    }

    @Test
    public void goneRowsAreRemovedAndOthersStay() {
        Parent p = new Parent("a", "b", "c");
        ChildOrder.sync(p, Arrays.asList("a", "b"));
        assertEquals(Arrays.asList("a", "b"), p.list);
        assertEquals(1, p.moves);
    }

    @Test
    public void aRowThatStartsMovesUpAndTheRowsBeforeItStay() {
        // A queued row moves up once, when it starts.
        Parent p = new Parent("zim", "books", "kolibri");
        ChildOrder.sync(p, Arrays.asList("zim", "kolibri", "books"));
        assertEquals(Arrays.asList("zim", "kolibri", "books"), p.list);
        assertEquals("zim", p.list.get(0));
    }

    @Test
    public void newRowInTheMiddleKeepsTheFirstRow() {
        Parent p = new Parent("a", "c");
        ChildOrder.sync(p, Arrays.asList("a", "b", "c"));
        assertEquals(Arrays.asList("a", "b", "c"), p.list);
        assertEquals(1, p.moves);
    }

    @Test
    public void emptyWantedClearsTheParent() {
        Parent p = new Parent("a", "b");
        ChildOrder.sync(p, new ArrayList<>());
        assertEquals(0, p.list.size());
    }
}
