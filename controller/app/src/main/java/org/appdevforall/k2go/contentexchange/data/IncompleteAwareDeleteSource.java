/*
 * ============================================================================
 * Name        : IncompleteAwareDeleteSource.java
 * Author      : AppDevForAll
 * Copyright   : Copyright (c) 2026 AppDevForAll
 * Description : K2GO-678. Deletes an incomplete ZIM download through dash-node,
 *               which owns the download (it stops the job first), and any other
 *               item through conex-core.
 * ============================================================================
 */
package org.appdevforall.k2go.contentexchange.data;

import org.appdevforall.k2go.contentexchange.domain.ContentDeleteSource;
import org.appdevforall.k2go.contentexchange.domain.ContentItem;
import org.appdevforall.k2go.contentexchange.domain.DeleteResult;
import org.appdevforall.k2go.contentexchange.domain.ItemRef;
import org.appdevforall.k2go.redesign.KiwixClient;
import org.json.JSONObject;

/** conex-core must never delete a file that aria2 can still write: only dash-node can stop that job. */
public final class IncompleteAwareDeleteSource implements ContentDeleteSource {

    private final ContentDeleteSource complete;
    private final java.util.function.Consumer<String> dropOrder;

    /**
     * @param dropOrder drops the app's own order of a file before the box delete, so the app never
     *                  downloads again what the user deleted (it runs whatever state the job has)
     */
    public IncompleteAwareDeleteSource(ContentDeleteSource complete, java.util.function.Consumer<String> dropOrder) {
        this.complete = complete;
        this.dropOrder = dropOrder;
    }

    @Override
    public DeleteResult delete(ItemRef ref) throws Exception {
        if (!ContentItem.APP_INCOMPLETE.equals(ref.app())) {
            return complete.delete(ref);
        }
        dropOrder.accept(ref.localRef());
        JSONObject response;
        try {
            response = KiwixClient.deletePartialNow(ref.localRef());
        } catch (Exception e) {
            // 409: the file is in a download of several files; the user stops that download first.
            if (String.valueOf(e.getMessage()).startsWith("HTTP 409")) return DeleteResult.failure(e.getMessage());
            throw e;
        }
        if (response.optBoolean("ok", false)) {
            return DeleteResult.ok(response.optLong("freedBytes", 0L));
        }
        return DeleteResult.failure(response.optString("error", ""));
    }
}
