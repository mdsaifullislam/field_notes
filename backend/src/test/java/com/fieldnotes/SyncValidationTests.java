package com.fieldnotes;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fieldnotes.dto.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Sync push validation and server-timestamp behaviour (issue #4):
 * bounded pushes, per-record rejections instead of silent skips, and
 * server-set updatedAt so a client clock cannot win last-write-wins.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public class SyncValidationTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    private String token;

    @BeforeEach
    public void setUp() throws Exception {
        String username = "sync_" + UUID.randomUUID().toString().substring(0, 8);
        RegisterRequest reg = new RegisterRequest();
        reg.setUsername(username);
        reg.setEmail(username + "@example.com");
        reg.setPassword("password123");
        reg.setFullName("Sync Tester");

        MvcResult res = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(reg)))
                .andExpect(status().isOk())
                .andReturn();
        AuthResponse auth = objectMapper.readValue(res.getResponse().getContentAsString(), AuthResponse.class);
        token = "Bearer " + auth.getToken();
    }

    private SyncPushResponse push(SyncPushRequest request) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/sync/push")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readValue(res.getResponse().getContentAsString(), SyncPushResponse.class);
    }

    private CustomerDto customer(String id, String name, Instant updatedAt) {
        CustomerDto dto = new CustomerDto();
        dto.setId(id);
        dto.setName(name);
        dto.setContactInformation("sync@example.com");
        dto.setUpdatedAt(updatedAt);
        return dto;
    }

    @Test
    public void futureClientTimestampIsClampedToServerTime() throws Exception {
        String id = UUID.randomUUID().toString();
        Instant farFuture = Instant.now().plus(3650, ChronoUnit.DAYS);

        SyncPushRequest request = new SyncPushRequest();
        CustomerDto dto = customer(id, "Future Clock Co", farFuture);
        dto.setCreatedAt(farFuture);
        request.getCustomers().add(dto);

        SyncPushResponse response = push(request);
        assertThat(response.isSuccess()).isTrue();
        assertThat(response.getSyncedCustomerIds()).containsExactly(id);

        MvcResult pull = mockMvc.perform(get("/api/sync/pull")
                        .header("Authorization", token))
                .andExpect(status().isOk())
                .andReturn();
        SyncPullResponse pulled = objectMapper.readValue(
                pull.getResponse().getContentAsString(), SyncPullResponse.class);
        CustomerDto stored = pulled.getCustomers().stream()
                .filter(c -> c.getId().equals(id)).findFirst().orElseThrow();
        // Neither timestamp may be the forged future value.
        assertThat(stored.getUpdatedAt()).isBefore(farFuture);
        assertThat(stored.getCreatedAt()).isBefore(farFuture);
        assertThat(stored.getUpdatedAt()).isBeforeOrEqualTo(pulled.getServerTime().plusSeconds(5));
    }

    @Test
    public void staleUpdateIsRejectedAndIdenticalRepushIsAcknowledged() throws Exception {
        String id = UUID.randomUUID().toString();
        SyncPushRequest create = new SyncPushRequest();
        create.getCustomers().add(customer(id, "Original", Instant.now()));
        assertThat(push(create).isSuccess()).isTrue();

        // An edit stamped before the stored server version loses and is reported.
        SyncPushRequest stale = new SyncPushRequest();
        stale.getCustomers().add(customer(id, "Stale Edit",
                Instant.now().minus(1, ChronoUnit.DAYS)));
        SyncPushResponse staleResponse = push(stale);
        assertThat(staleResponse.isSuccess()).isFalse();
        assertThat(staleResponse.getSyncedCustomerIds()).isEmpty();
        assertThat(staleResponse.getRejected()).hasSize(1);
        assertThat(staleResponse.getRejected().get(0).getEntityType()).isEqualTo("customer");
        assertThat(staleResponse.getRejected().get(0).getId()).isEqualTo(id);
        assertThat(staleResponse.getRejected().get(0).getReason()).contains("Conflict");

        // Re-pushing the stored content unchanged is an idempotent ack,
        // even with an old client timestamp.
        SyncPushRequest identical = new SyncPushRequest();
        identical.getCustomers().add(customer(id, "Original",
                Instant.now().minus(1, ChronoUnit.DAYS)));
        SyncPushResponse identicalResponse = push(identical);
        assertThat(identicalResponse.isSuccess()).isTrue();
        assertThat(identicalResponse.getSyncedCustomerIds()).containsExactly(id);
    }

    @Test
    public void missingParentIsReportedNotSilentlySkipped() throws Exception {
        String siteId = UUID.randomUUID().toString();
        SyncPushRequest request = new SyncPushRequest();
        SiteDto site = new SiteDto();
        site.setId(siteId);
        site.setCustomerId(UUID.randomUUID().toString());
        site.setName("Orphan Site");
        request.getSites().add(site);

        SyncPushResponse response = push(request);
        assertThat(response.isSuccess()).isFalse();
        assertThat(response.getSyncedSiteIds()).isEmpty();
        assertThat(response.getRejected()).hasSize(1);
        assertThat(response.getRejected().get(0).getId()).isEqualTo(siteId);
        assertThat(response.getRejected().get(0).getReason()).contains("Parent customer not found");
    }

    @Test
    public void invalidRecordIsRejectedWhileValidSiblingSyncs() throws Exception {
        String customerId = UUID.randomUUID().toString();
        String siteId = UUID.randomUUID().toString();
        String badNoteId = UUID.randomUUID().toString();
        String goodNoteId = UUID.randomUUID().toString();

        SyncPushRequest request = new SyncPushRequest();
        request.getCustomers().add(customer(customerId, "Valid Co", Instant.now()));

        SiteDto site = new SiteDto();
        site.setId(siteId);
        site.setCustomerId(customerId);
        site.setName("Valid Site");
        request.getSites().add(site);

        FieldNoteDto bad = new FieldNoteDto();
        bad.setId(badNoteId);
        bad.setSiteId(siteId);
        bad.setTitle("Bad status and photo");
        bad.setStatus("Whatever");
        bad.setPhotoUrl("https://evil.example/track.png");
        request.getNotes().add(bad);

        FieldNoteDto good = new FieldNoteDto();
        good.setId(goodNoteId);
        good.setSiteId(siteId);
        good.setTitle("Good note");
        good.setStatus("Completed");
        request.getNotes().add(good);

        SyncPushResponse response = push(request);
        assertThat(response.isSuccess()).isFalse();
        assertThat(response.getSyncedCustomerIds()).containsExactly(customerId);
        assertThat(response.getSyncedSiteIds()).containsExactly(siteId);
        assertThat(response.getSyncedNoteIds()).containsExactly(goodNoteId);
        assertThat(response.getRejected()).hasSize(1);
        assertThat(response.getRejected().get(0).getId()).isEqualTo(badNoteId);
    }

    @Test
    public void oversizedPushIsRejectedWith400() throws Exception {
        SyncPushRequest request = new SyncPushRequest();
        for (int i = 0; i < SyncPushRequest.MAX_PER_TYPE + 1; i++) {
            request.getCustomers().add(customer(UUID.randomUUID().toString(), "Co " + i, Instant.now()));
        }
        mockMvc.perform(post("/api/sync/push")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest());
    }

    @Test
    public void crudCreateIgnoresClientTimestampsAndDeletedFlag() throws Exception {
        Instant farFuture = Instant.now().plus(3650, ChronoUnit.DAYS);
        CustomerDto dto = customer(UUID.randomUUID().toString(), "Crud Co", farFuture);
        dto.setCreatedAt(farFuture);
        dto.setDeleted(true);

        MvcResult res = mockMvc.perform(post("/api/customers")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(dto)))
                .andExpect(status().isOk())
                .andReturn();
        CustomerDto created = objectMapper.readValue(
                res.getResponse().getContentAsString(), CustomerDto.class);
        assertThat(created.isDeleted()).isFalse();
        assertThat(created.getCreatedAt()).isBefore(farFuture);
        assertThat(created.getUpdatedAt()).isBefore(farFuture);
    }
}
