package com.fieldnotes.dto;

/**
 * A single record that was not applied during a sync push, with the reason.
 * Returned in {@link SyncPushResponse#getRejected()} so the client can keep
 * the record marked unsynced and surface the problem instead of assuming
 * the push succeeded.
 */
public class SyncRejection {
    /** One of "customer", "site", "note". */
    private String entityType;
    /** Client-supplied id of the rejected record (may be null if none was sent). */
    private String id;
    private String reason;

    public SyncRejection() {}

    public SyncRejection(String entityType, String id, String reason) {
        this.entityType = entityType;
        this.id = id;
        this.reason = reason;
    }

    public String getEntityType() { return entityType; }
    public void setEntityType(String entityType) { this.entityType = entityType; }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
}
