package com.fieldnotes.dto;

import jakarta.validation.constraints.Size;

import java.util.ArrayList;
import java.util.List;

public class SyncPushRequest {
    /** Maximum records of each type accepted in a single push. */
    public static final int MAX_PER_TYPE = 500;
    /** Maximum records across all types accepted in a single push. */
    public static final int MAX_TOTAL = 1000;

    @Size(max = MAX_PER_TYPE, message = "Too many customers in one sync push (max " + MAX_PER_TYPE + ")")
    private List<CustomerDto> customers = new ArrayList<>();
    @Size(max = MAX_PER_TYPE, message = "Too many sites in one sync push (max " + MAX_PER_TYPE + ")")
    private List<SiteDto> sites = new ArrayList<>();
    @Size(max = MAX_PER_TYPE, message = "Too many notes in one sync push (max " + MAX_PER_TYPE + ")")
    private List<FieldNoteDto> notes = new ArrayList<>();

    public SyncPushRequest() {}

    public List<CustomerDto> getCustomers() { return customers; }
    public void setCustomers(List<CustomerDto> customers) { this.customers = customers; }

    public List<SiteDto> getSites() { return sites; }
    public void setSites(List<SiteDto> sites) { this.sites = sites; }

    public List<FieldNoteDto> getNotes() { return notes; }
    public void setNotes(List<FieldNoteDto> notes) { this.notes = notes; }
}

