package com.fieldnotes.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;

public class SiteDto {
    @Size(max = 36, message = "Site id must be at most 36 characters")
    private String id;

    @NotBlank(message = "Customer ID is required")
    @Size(max = 36, message = "Customer ID must be at most 36 characters")
    private String customerId;

    @Size(max = 200)
    private String customerName;

    @NotBlank(message = "Site name is required")
    @Size(max = 200, message = "Site name must be at most 200 characters")
    private String name;

    @Size(max = 500, message = "Address must be at most 500 characters")
    private String address;
    private int noteCount;
    private boolean deleted;
    private Instant createdAt;
    private Instant updatedAt;

    public SiteDto() {}

    public SiteDto(String id, String customerId, String customerName, String name, String address, int noteCount, boolean deleted, Instant createdAt, Instant updatedAt) {
        this.id = id;
        this.customerId = customerId;
        this.customerName = customerName;
        this.name = name;
        this.address = address;
        this.noteCount = noteCount;
        this.deleted = deleted;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getCustomerId() { return customerId; }
    public void setCustomerId(String customerId) { this.customerId = customerId; }

    public String getCustomerName() { return customerName; }
    public void setCustomerName(String customerName) { this.customerName = customerName; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getAddress() { return address; }
    public void setAddress(String address) { this.address = address; }

    public int getNoteCount() { return noteCount; }
    public void setNoteCount(int noteCount) { this.noteCount = noteCount; }

    public boolean isDeleted() { return deleted; }
    public void setDeleted(boolean deleted) { this.deleted = deleted; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}

