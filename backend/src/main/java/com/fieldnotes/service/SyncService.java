package com.fieldnotes.service;

import com.fieldnotes.dto.*;
import com.fieldnotes.model.Customer;
import com.fieldnotes.model.FieldNote;
import com.fieldnotes.model.Site;
import com.fieldnotes.model.User;
import com.fieldnotes.repository.CustomerRepository;
import com.fieldnotes.repository.FieldNoteRepository;
import com.fieldnotes.repository.SiteRepository;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class SyncService {

    private final CustomerRepository customerRepository;
    private final SiteRepository siteRepository;
    private final FieldNoteRepository fieldNoteRepository;
    private final CustomerService customerService;
    private final SiteService siteService;
    private final FieldNoteService fieldNoteService;
    private final Validator validator;

    public SyncService(CustomerRepository customerRepository,
                       SiteRepository siteRepository,
                       FieldNoteRepository fieldNoteRepository,
                       CustomerService customerService,
                       SiteService siteService,
                       FieldNoteService fieldNoteService,
                       Validator validator) {
        this.customerRepository = customerRepository;
        this.siteRepository = siteRepository;
        this.fieldNoteRepository = fieldNoteRepository;
        this.customerService = customerService;
        this.siteService = siteService;
        this.fieldNoteService = fieldNoteService;
        this.validator = validator;
    }

    @Transactional(readOnly = true)
    public SyncPullResponse pullSync(User user, Instant since) {
        Instant serverTime = Instant.now();
        List<CustomerDto> customers;
        List<SiteDto> sites;
        List<FieldNoteDto> notes;

        // A client clock ahead of the server must not push the delta window
        // into the future and hide records; clamp to server time. The
        // response carries serverTime, which the client stores as its next
        // last-sync point.
        Instant effectiveSince = (since != null && since.isAfter(serverTime)) ? serverTime : since;

        if (effectiveSince == null || effectiveSince.toEpochMilli() <= 0) {
            customers = customerRepository.findByUserIdAndDeletedFalseOrderByNameAsc(user.getId())
                    .stream().map(customerService::toDto).collect(Collectors.toList());
            sites = siteRepository.findByCustomerUserIdAndDeletedFalseOrderByNameAsc(user.getId())
                    .stream().map(siteService::toDto).collect(Collectors.toList());
            notes = fieldNoteRepository.findAllByUserIdWithDetails(user.getId())
                    .stream().map(fieldNoteService::toDto).collect(Collectors.toList());
        } else {
            customers = customerRepository.findByUserIdAndUpdatedAtAfter(user.getId(), effectiveSince)
                    .stream().map(customerService::toDto).collect(Collectors.toList());
            sites = siteRepository.findByCustomerUserIdAndUpdatedAtAfter(user.getId(), effectiveSince)
                    .stream().map(siteService::toDto).collect(Collectors.toList());
            notes = fieldNoteRepository.findByUserIdAndUpdatedAtAfter(user.getId(), effectiveSince)
                    .stream().map(fieldNoteService::toDto).collect(Collectors.toList());
        }

        return new SyncPullResponse(serverTime, customers, sites, notes);
    }

    /**
     * Applies a bounded batch of offline changes.
     *
     * <p>Server time is authoritative: {@code updatedAt} is always set by the
     * server when a record is applied, and a client-supplied {@code updatedAt}
     * in the future is clamped to server time before it is used for the
     * last-write-wins comparison, so a skewed or forged device clock cannot
     * win forever. A record whose (clamped) client timestamp is not newer
     * than the stored server timestamp is rejected as a conflict unless its
     * content is identical to what is stored, in which case it is
     * acknowledged as already synced (idempotent re-push).
     *
     * <p>Nothing is skipped silently: every record that is not applied is
     * returned in {@link SyncPushResponse#getRejected()} with a reason, and
     * {@code success} is true only when nothing was rejected. The synced-id
     * lists contain exactly the records that were applied or already present.
     */
    @Transactional
    public SyncPushResponse pushSync(User user, SyncPushRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Sync push request is required");
        }
        List<CustomerDto> customers = nullToEmpty(request.getCustomers());
        List<SiteDto> sites = nullToEmpty(request.getSites());
        List<FieldNoteDto> notes = nullToEmpty(request.getNotes());
        int total = customers.size() + sites.size() + notes.size();
        if (customers.size() > SyncPushRequest.MAX_PER_TYPE
                || sites.size() > SyncPushRequest.MAX_PER_TYPE
                || notes.size() > SyncPushRequest.MAX_PER_TYPE
                || total > SyncPushRequest.MAX_TOTAL) {
            throw new IllegalArgumentException(
                    "Sync push too large: at most " + SyncPushRequest.MAX_PER_TYPE
                            + " records per type and " + SyncPushRequest.MAX_TOTAL + " in total");
        }

        Instant serverTime = Instant.now();
        List<String> syncedCustomers = new ArrayList<>();
        List<String> syncedSites = new ArrayList<>();
        List<String> syncedNotes = new ArrayList<>();
        List<SyncRejection> rejected = new ArrayList<>();

        // 1. Process Customers
        Set<String> seenCustomerIds = new HashSet<>();
        for (CustomerDto dto : customers) {
            if (dto == null) {
                rejected.add(new SyncRejection("customer", null, "Record is empty"));
                continue;
            }
            String id = resolveId(dto.getId());
            String error = validationError(dto);
            if (error == null && !seenCustomerIds.add(id)) {
                error = "Duplicate id in the same push";
            }
            if (error != null) {
                rejected.add(new SyncRejection("customer", id, error));
                continue;
            }
            Optional<Customer> existing = customerRepository.findByIdAndUserId(id, user.getId());
            if (existing.isEmpty() && customerRepository.existsById(id)) {
                rejected.add(new SyncRejection("customer", id, "Id is already in use"));
                continue;
            }
            if (existing.isPresent()) {
                Customer customer = existing.get();
                if (sameCustomer(customer, dto)) {
                    syncedCustomers.add(id);
                    continue;
                }
                error = conflictError(dto.getUpdatedAt(), customer.getUpdatedAt(), serverTime);
                if (error != null) {
                    rejected.add(new SyncRejection("customer", id, error));
                    continue;
                }
                customer.setName(dto.getName());
                customer.setContactInformation(dto.getContactInformation());
                customer.setDeleted(dto.isDeleted());
                customer.setUpdatedAt(serverTime);
                customerRepository.save(customer);
            } else {
                Customer customer = new Customer(id, user, dto.getName(), dto.getContactInformation());
                customer.setCreatedAt(clampToServer(dto.getCreatedAt(), serverTime));
                customer.setUpdatedAt(serverTime);
                customer.setDeleted(dto.isDeleted());
                customerRepository.save(customer);
            }
            syncedCustomers.add(id);
        }

        // 2. Process Sites
        Set<String> seenSiteIds = new HashSet<>();
        for (SiteDto dto : sites) {
            if (dto == null) {
                rejected.add(new SyncRejection("site", null, "Record is empty"));
                continue;
            }
            String id = resolveId(dto.getId());
            String error = validationError(dto);
            if (error == null && !seenSiteIds.add(id)) {
                error = "Duplicate id in the same push";
            }
            if (error != null) {
                rejected.add(new SyncRejection("site", id, error));
                continue;
            }
            Optional<Customer> customerOpt = customerRepository.findByIdAndUserId(dto.getCustomerId(), user.getId());
            if (customerOpt.isEmpty()) {
                rejected.add(new SyncRejection("site", id,
                        "Parent customer not found: " + dto.getCustomerId()));
                continue;
            }
            Customer customer = customerOpt.get();
            Optional<Site> existing = siteRepository.findByIdAndCustomerUserId(id, user.getId());
            if (existing.isEmpty() && siteRepository.existsById(id)) {
                rejected.add(new SyncRejection("site", id, "Id is already in use"));
                continue;
            }
            if (existing.isPresent()) {
                Site site = existing.get();
                if (sameSite(site, dto)) {
                    syncedSites.add(id);
                    continue;
                }
                error = conflictError(dto.getUpdatedAt(), site.getUpdatedAt(), serverTime);
                if (error != null) {
                    rejected.add(new SyncRejection("site", id, error));
                    continue;
                }
                site.setCustomer(customer);
                site.setName(dto.getName());
                site.setAddress(dto.getAddress());
                site.setDeleted(dto.isDeleted());
                site.setUpdatedAt(serverTime);
                siteRepository.save(site);
            } else {
                Site site = new Site(id, customer, dto.getName(), dto.getAddress());
                site.setCreatedAt(clampToServer(dto.getCreatedAt(), serverTime));
                site.setUpdatedAt(serverTime);
                site.setDeleted(dto.isDeleted());
                siteRepository.save(site);
            }
            syncedSites.add(id);
        }

        // 3. Process Field Notes
        Set<String> seenNoteIds = new HashSet<>();
        for (FieldNoteDto dto : notes) {
            if (dto == null) {
                rejected.add(new SyncRejection("note", null, "Record is empty"));
                continue;
            }
            String id = resolveId(dto.getId());
            String error = validationError(dto);
            if (error == null && !seenNoteIds.add(id)) {
                error = "Duplicate id in the same push";
            }
            if (error != null) {
                rejected.add(new SyncRejection("note", id, error));
                continue;
            }
            Optional<Site> siteOpt = siteRepository.findByIdAndCustomerUserId(dto.getSiteId(), user.getId());
            if (siteOpt.isEmpty()) {
                rejected.add(new SyncRejection("note", id,
                        "Parent site not found: " + dto.getSiteId()));
                continue;
            }
            Site site = siteOpt.get();
            Optional<FieldNote> existing = fieldNoteRepository.findByIdAndUserIdWithDetails(id, user.getId());
            if (existing.isEmpty() && fieldNoteRepository.existsById(id)) {
                rejected.add(new SyncRejection("note", id, "Id is already in use"));
                continue;
            }
            if (existing.isPresent()) {
                FieldNote note = existing.get();
                if (sameNote(note, dto)) {
                    syncedNotes.add(id);
                    continue;
                }
                error = conflictError(dto.getUpdatedAt(), note.getUpdatedAt(), serverTime);
                if (error != null) {
                    rejected.add(new SyncRejection("note", id, error));
                    continue;
                }
                note.setSite(site);
                note.setTitle(dto.getTitle());
                note.setDescription(dto.getDescription());
                note.setLatitude(dto.getLatitude());
                note.setLongitude(dto.getLongitude());
                note.setLocationName(dto.getLocationName());
                if (dto.getDateTime() != null) note.setDateTime(dto.getDateTime());
                if (isNotBlank(dto.getStatus())) note.setStatus(dto.getStatus());
                if (isNotBlank(dto.getPhotoUrl())) note.setPhotoUrl(dto.getPhotoUrl());
                note.setDeleted(dto.isDeleted());
                note.setUpdatedAt(serverTime);
                fieldNoteRepository.save(note);
            } else {
                FieldNote note = new FieldNote(
                        id,
                        site,
                        dto.getTitle(),
                        dto.getDescription(),
                        dto.getLatitude(),
                        dto.getLongitude(),
                        dto.getLocationName(),
                        dto.getDateTime() != null ? dto.getDateTime() : serverTime,
                        isNotBlank(dto.getStatus()) ? dto.getStatus() : "Draft",
                        isNotBlank(dto.getPhotoUrl()) ? dto.getPhotoUrl() : null
                );
                note.setCreatedAt(clampToServer(dto.getCreatedAt(), serverTime));
                note.setUpdatedAt(serverTime);
                note.setDeleted(dto.isDeleted());
                fieldNoteRepository.save(note);
            }
            syncedNotes.add(id);
        }

        SyncPushResponse response = new SyncPushResponse(
                serverTime, rejected.isEmpty(), syncedCustomers, syncedSites, syncedNotes);
        response.setRejected(rejected);
        return response;
    }

    /**
     * Returns a rejection reason if the client's edit is not newer than the
     * stored record, or null if it may be applied. Client timestamps in the
     * future are clamped to server time; a stored timestamp in the future
     * (written before server timestamps were enforced) is likewise treated
     * as server time so it cannot block edits forever.
     */
    private String conflictError(Instant clientUpdatedAt, Instant storedUpdatedAt, Instant serverTime) {
        if (clientUpdatedAt == null) {
            return "updatedAt is required to update an existing record";
        }
        Instant client = clampToServer(clientUpdatedAt, serverTime);
        Instant stored = storedUpdatedAt == null ? Instant.EPOCH : clampToServer(storedUpdatedAt, serverTime);
        if (!client.isAfter(stored)) {
            return "Conflict: server version is newer (server updatedAt " + storedUpdatedAt
                    + "); pull before pushing this record again";
        }
        return null;
    }

    /** Past client creation times are kept (offline creation); future ones are clamped. */
    private Instant clampToServer(Instant instant, Instant serverTime) {
        if (instant == null || instant.isAfter(serverTime)) {
            return serverTime;
        }
        return instant;
    }

    private String validationError(Object dto) {
        Set<ConstraintViolation<Object>> violations = validator.validate(dto);
        if (violations.isEmpty()) {
            return null;
        }
        return violations.stream()
                .map(v -> v.getPropertyPath() + ": " + v.getMessage())
                .sorted()
                .collect(Collectors.joining("; "));
    }

    private boolean sameCustomer(Customer customer, CustomerDto dto) {
        return Objects.equals(customer.getName(), dto.getName())
                && Objects.equals(customer.getContactInformation(), dto.getContactInformation())
                && customer.isDeleted() == dto.isDeleted();
    }

    private boolean sameSite(Site site, SiteDto dto) {
        return Objects.equals(site.getCustomer().getId(), dto.getCustomerId())
                && Objects.equals(site.getName(), dto.getName())
                && Objects.equals(site.getAddress(), dto.getAddress())
                && site.isDeleted() == dto.isDeleted();
    }

    private boolean sameNote(FieldNote note, FieldNoteDto dto) {
        return Objects.equals(note.getSite().getId(), dto.getSiteId())
                && Objects.equals(note.getTitle(), dto.getTitle())
                && Objects.equals(note.getDescription(), dto.getDescription())
                && Objects.equals(note.getLatitude(), dto.getLatitude())
                && Objects.equals(note.getLongitude(), dto.getLongitude())
                && Objects.equals(note.getLocationName(), dto.getLocationName())
                && (dto.getDateTime() == null || Objects.equals(note.getDateTime(), dto.getDateTime()))
                && (!isNotBlank(dto.getStatus()) || Objects.equals(note.getStatus(), dto.getStatus()))
                && (!isNotBlank(dto.getPhotoUrl()) || Objects.equals(note.getPhotoUrl(), dto.getPhotoUrl()))
                && note.isDeleted() == dto.isDeleted();
    }

    private String resolveId(String id) {
        return (id != null && !id.isBlank()) ? id : UUID.randomUUID().toString();
    }

    private boolean isNotBlank(String value) {
        return value != null && !value.isBlank();
    }

    private <T> List<T> nullToEmpty(List<T> list) {
        return list != null ? list : List.of();
    }
}
