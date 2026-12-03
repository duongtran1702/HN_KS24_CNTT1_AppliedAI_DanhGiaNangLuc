package vn.rikkei.helpdesk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;
import vn.rikkei.helpdesk.ticket.Ticket;
import vn.rikkei.helpdesk.ticket.TicketRepository;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class TicketFresherTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TicketRepository ticketRepository;

    @Test
    void assign_tuOpenChuyenInProgressVaLuuEmailChuThuongRoiDoiNguoiPhuTrach() throws Exception {
        long id = taoTicketQuaApi("khach@example.com", "Can phan cong", "MEDIUM");

        mvc.perform(post("/api/tickets/{id}/assign", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assignee\":\"CS5@HelpDesk.VN\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.assignee").value("cs5@helpdesk.vn"));

        mvc.perform(post("/api/tickets/{id}/assign", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assignee\":\"CS6@HelpDesk.VN\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.assignee").value("cs6@helpdesk.vn"));
    }

    @Test
    void assign_emailKhongHopLeHoacThieuTra400ValidationFailed() throws Exception {
        long id = taoTicketQuaApi("khach2@example.com", "Email sai", "MEDIUM");

        mvc.perform(post("/api/tickets/{id}/assign", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assignee\":\"khong-phai-email\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details[0].field").value("assignee"));

        mvc.perform(post("/api/tickets/{id}/assign", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assignee\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));
    }

    @Test
    void assign_khongTimThayHoacTrangThaiResolvedClosedTra404Va409() throws Exception {
        mvc.perform(post("/api/tickets/{id}/assign", 999999L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assignee\":\"cs5@helpdesk.vn\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));

        long id = taoTicketQuaApi("khach3@example.com", "Da xong", "MEDIUM");
        mvc.perform(patch("/api/tickets/{id}/status", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"IN_PROGRESS\"}"))
                .andExpect(status().isOk());
        mvc.perform(patch("/api/tickets/{id}/status", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"RESOLVED\"}"))
                .andExpect(status().isOk());

        mvc.perform(post("/api/tickets/{id}/assign", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assignee\":\"cs5@helpdesk.vn\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("INVALID_STATE"));

        mvc.perform(patch("/api/tickets/{id}/status", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"CLOSED\"}"))
                .andExpect(status().isOk());

        mvc.perform(post("/api/tickets/{id}/assign", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assignee\":\"cs5@helpdesk.vn\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("INVALID_STATE"));
    }

    @Test
    void slaBreaches_locDungTrangThaiNguongGioVaSapXepDungThuTu() throws Exception {
        LocalDateTime now = LocalDateTime.now().withNano(0);

        // Không trễ: hoursOpen == slaHours (4 == 4)
        Ticket dungNguong = luuTicket("Dung nguong URGENT", "URGENT", "OPEN", now.minusHours(4).minusMinutes(30));
        // Không tính vì đã RESOLVED / CLOSED dù rất cũ
        Ticket daResolved = luuTicket("Da resolved", "HIGH", "RESOLVED", now.minusHours(100));
        Ticket daClosed = luuTicket("Da closed", "LOW", "CLOSED", now.minusHours(500));

        // Trễ SLA:
        // treD và treE cùng mức trễ 496 giờ -> id nhỏ (treD) đứng trước id lớn (treE)
        Ticket treD = luuTicket("Tre URGENT 496", "URGENT", "OPEN", now.minusHours(500).minusMinutes(10));
        Ticket treE = luuTicket("Tre HIGH 496", "HIGH", "IN_PROGRESS", now.minusHours(520).minusMinutes(10));
        // treF trễ 528 giờ -> đứng trước treD và treE
        Ticket treF = luuTicket("Tre MEDIUM 528", "MEDIUM", "OPEN", now.minusHours(600).minusMinutes(10));
        // treG trễ 1 giờ (LOW: 169 > 168)
        Ticket treG = luuTicket("Tre LOW 1", "LOW", "OPEN", now.minusHours(169).minusMinutes(10));

        MvcResult res = mvc.perform(get("/api/tickets/sla-breaches"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode arr = objectMapper.readTree(res.getResponse().getContentAsString());
        assertTrue(arr.isArray());

        Map<Long, JsonNode> byId = new HashMap<>();
        Map<Long, Integer> indexById = new HashMap<>();
        for (int i = 0; i < arr.size(); i++) {
            JsonNode item = arr.get(i);
            long itemId = item.get("id").asLong();
            byId.put(itemId, item);
            indexById.put(itemId, i);
        }

        assertFalse(byId.containsKey(dungNguong.getId()));
        assertFalse(byId.containsKey(daResolved.getId()));
        assertFalse(byId.containsKey(daClosed.getId()));

        assertTrue(byId.containsKey(treF.getId()));
        assertTrue(byId.containsKey(treD.getId()));
        assertTrue(byId.containsKey(treE.getId()));
        assertTrue(byId.containsKey(treG.getId()));

        JsonNode itemF = byId.get(treF.getId());
        assertEquals("Tre MEDIUM 528", itemF.get("subject").asText());
        assertEquals("MEDIUM", itemF.get("priority").asText());
        assertEquals("OPEN", itemF.get("status").asText());
        assertEquals(72, itemF.get("slaHours").asInt());
        assertTrue(itemF.get("hoursOpen").asLong() >= 600);
        assertFalse(itemF.get("createdAt").asText().isBlank());

        assertEquals(4, byId.get(treD.getId()).get("slaHours").asInt());
        assertEquals(24, byId.get(treE.getId()).get("slaHours").asInt());
        assertEquals(168, byId.get(treG.getId()).get("slaHours").asInt());

        assertTrue(indexById.get(treF.getId()) < indexById.get(treD.getId()));
        assertTrue(indexById.get(treD.getId()) < indexById.get(treE.getId()));
        assertTrue(indexById.get(treE.getId()) < indexById.get(treG.getId()));

        for (int i = 0; i < arr.size() - 1; i++) {
            JsonNode cur = arr.get(i);
            JsonNode nxt = arr.get(i + 1);
            long breachCur = cur.get("hoursOpen").asLong() - cur.get("slaHours").asLong();
            long breachNxt = nxt.get("hoursOpen").asLong() - nxt.get("slaHours").asLong();
            assertTrue(breachCur >= breachNxt, "Mức trễ phải giảm dần");
            if (breachCur == breachNxt) {
                assertTrue(cur.get("id").asLong() < nxt.get("id").asLong(), "Cùng mức trễ thì id tăng dần");
            }
        }
    }

    @Test
    void stats_traDu4KhoaVaDemChinhXac() throws Exception {
        JsonNode before = objectMapper.readTree(
                mvc.perform(get("/api/tickets/stats"))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString());

        for (String st : List.of("OPEN", "IN_PROGRESS", "RESOLVED", "CLOSED")) {
            assertTrue(before.get("byStatus").has(st), "Thiếu khoá status " + st);
        }
        for (String pr : List.of("LOW", "MEDIUM", "HIGH", "URGENT")) {
            assertTrue(before.get("byPriority").has(pr), "Thiếu khoá priority " + pr);
        }

        luuTicket("Stats 1", "URGENT", "OPEN", LocalDateTime.now().minusHours(1));
        luuTicket("Stats 2", "LOW", "CLOSED", LocalDateTime.now().minusHours(2));

        JsonNode after = objectMapper.readTree(
                mvc.perform(get("/api/tickets/stats"))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString());

        assertEquals(before.get("total").asLong() + 2, after.get("total").asLong());
        assertEquals(before.get("byStatus").get("OPEN").asLong() + 1, after.get("byStatus").get("OPEN").asLong());
        assertEquals(before.get("byStatus").get("CLOSED").asLong() + 1, after.get("byStatus").get("CLOSED").asLong());
        assertEquals(before.get("byPriority").get("URGENT").asLong() + 1, after.get("byPriority").get("URGENT").asLong());
        assertEquals(before.get("byPriority").get("LOW").asLong() + 1, after.get("byPriority").get("LOW").asLong());
    }

    @Test
    void stats_khiTrongDuLieuVanDu4KhoaBang0() throws Exception {
        ticketRepository.deleteAllInBatch();

        mvc.perform(get("/api/tickets/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0))
                .andExpect(jsonPath("$.byStatus.OPEN").value(0))
                .andExpect(jsonPath("$.byStatus.IN_PROGRESS").value(0))
                .andExpect(jsonPath("$.byStatus.RESOLVED").value(0))
                .andExpect(jsonPath("$.byStatus.CLOSED").value(0))
                .andExpect(jsonPath("$.byPriority.LOW").value(0))
                .andExpect(jsonPath("$.byPriority.MEDIUM").value(0))
                .andExpect(jsonPath("$.byPriority.HIGH").value(0))
                .andExpect(jsonPath("$.byPriority.URGENT").value(0));
    }

    private long taoTicketQuaApi(String email, String subject, String priority) throws Exception {
        String body = objectMapper.writeValueAsString(Map.of(
                "customerEmail", email,
                "subject", subject,
                "body", "Chi tiết",
                "priority", priority));
        MvcResult res = mvc.perform(post("/api/tickets")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asLong();
    }

    private Ticket luuTicket(String subject, String priority, String status, LocalDateTime createdAt) {
        Ticket t = new Ticket();
        t.setCustomerEmail("sla@example.com");
        t.setSubject(subject);
        t.setBody("Nội dung SLA");
        t.setPriority(priority);
        t.setStatus(status);
        t.setCreatedAt(createdAt);
        return ticketRepository.saveAndFlush(t);
    }
}
