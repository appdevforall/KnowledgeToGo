package org.appdevforall.k2go.contentexchange.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** K2GO-678: the done part of an incomplete download goes with the item, and is not known by default. */
public class ContentItemTest {

    @Test
    public void completeContentHasNoPercent() {
        ContentItem item = new ContentItem("kiwix", "zim", "Wikipedia", 1000L, "wikipedia.zim");
        assertTrue(item.isComplete());
        assertEquals(-1, item.percent());
    }

    @Test
    public void incompleteDownloadKeepsItsPercent() {
        ContentItem item = new ContentItem(ContentItem.APP_INCOMPLETE, "paused", "a.zim", 298033152L, "a.zim", 13);
        assertFalse(item.isComplete());
        assertEquals(13, item.percent());
        assertEquals("paused", item.kind());
    }
}
