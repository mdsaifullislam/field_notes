package com.fieldnotes.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;

public class FieldNoteDto {
    @Size(max = 36, message = "Note id must be at most 36 characters")
    private String id;

    @NotBlank(message = "Site ID is required")
    @Size(max = 36, message = "Site ID must be at most 36 characters")
    private String siteId;

    @Size(max = 200)
    private String siteName;
    @Size(max = 36)
    private String customerId;
    @Size(max = 200)
    private String customerName;

    @NotBlank(message = "Title is required")
    @Size(max = 250, message = "Title must be at most 250 characters")
    private String title;

    @Size(max = 10000, message = "Description must be at most 10000 characters")
    private String description;
    @DecimalMin(value = "-90.0", message = "Latitude must be between -90 and 90")
    @DecimalMax(value = "90.0", message = "Latitude must be between -90 and 90")
    private Double latitude;
    @DecimalMin(value = "-180.0", message = "Longitude must be between -180 and 180")
    @DecimalMax(value = "180.0", message = "Longitude must be between -180 and 180")
    private Double longitude;
    @Size(max = 300, message = "Location name must be at most 300 characters")
    private String locationName;
    private Instant dateTime;
    @Pattern(regexp = "(Draft|In Progress|Completed|Pending)?",
            message = "Status must be one of: Draft, In Progress, Completed, Pending")
    private String status;
    // Only server-issued upload paths are accepted; arbitrary client URLs are not trusted.
    @Size(max = 500, message = "Photo URL must be at most 500 characters")
    @Pattern(regexp = "^(/uploads/[A-Za-z0-9][A-Za-z0-9._-]*)?$",
            message = "Photo URL must be a server upload path (/uploads/...")
    private String photoUrl;
    private boolean deleted;
    private Instant createdAt;
    private Instant updatedAt;

    public FieldNoteDto() {}

    public FieldNoteDto(String id, String siteId, String siteName, String customerId, String customerName,
                        String title, String description, Double latitude, Double longitude, String locationName,
                        Instant dateTime, String status, String photoUrl, boolean deleted, Instant createdAt, Instant updatedAt) {
        this.id = id;
        this.siteId = siteId;
        this.siteName = siteName;
        this.customerId = customerId;
        this.customerName = customerName;
        this.title = title;
        this.description = description;
        this.latitude = latitude;
        this.longitude = longitude;
        this.locationName = locationName;
        this.dateTime = dateTime;
        this.status = status;
        this.photoUrl = photoUrl;
        this.deleted = deleted;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getSiteId() { return siteId; }
    public void setSiteId(String siteId) { this.siteId = siteId; }

    public String getSiteName() { return siteName; }
    public void setSiteName(String siteName) { this.siteName = siteName; }

    public String getCustomerId() { return customerId; }
    public void setCustomerId(String customerId) { this.customerId = customerId; }

    public String getCustomerName() { return customerName; }
    public void setCustomerName(String customerName) { this.customerName = customerName; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public Double getLatitude() { return latitude; }
    public void setLatitude(Double latitude) { this.latitude = latitude; }

    public Double getLongitude() { return longitude; }
    public void setLongitude(Double longitude) { this.longitude = longitude; }

    public String getLocationName() { return locationName; }
    public void setLocationName(String locationName) { this.locationName = locationName; }

    public Instant getDateTime() { return dateTime; }
    public void setDateTime(Instant dateTime) { this.dateTime = dateTime; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getPhotoUrl() { return photoUrl; }
    public void setPhotoUrl(String photoUrl) { this.photoUrl = photoUrl; }

    public boolean isDeleted() { return deleted; }
    public void setDeleted(boolean deleted) { this.deleted = deleted; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}

