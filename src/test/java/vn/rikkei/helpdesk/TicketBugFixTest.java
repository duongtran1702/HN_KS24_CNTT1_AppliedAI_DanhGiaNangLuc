package vn.rikkei.helpdesk;

import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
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
class TicketBugFixTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TicketRepository ticketRepository;

    @Test
    void b1_danhSachSapXepMoiNhatTruocVaIdGiamDanKhiBangNhau() throws Exception {
        LocalDateTime cungThoiDiem = LocalDateTime.now().plusDays(1).withNano(0);

        Ticket cuHon = new Ticket();
        cuHon.setCustomerEmail("test1@example.com");
        cuHon.setSubject("Ticket cu hon");
        cuHon.setBody("Noi dung 1");
        cuHon.setPriority("MEDIUM");
        cuHon.setStatus("OPEN");
        cuHon.setCreatedAt(cungThoiDiem.minusHours(1));
        cuHon = ticketRepository.saveAndFlush(cuHon);

        Ticket bangThoiDiemIdNho = new Ticket();
        bangThoiDiemIdNho.setCustomerEmail("test2@example.com");
        bangThoiDiemIdNho.setSubject("Ticket cung gio id nho");
        bangThoiDiemIdNho.setBody("Noi dung 2");
        bangThoiDiemIdNho.setPriority("MEDIUM");
        bangThoiDiemIdNho.setStatus("OPEN");
        bangThoiDiemIdNho.setCreatedAt(cungThoiDiem);
        bangThoiDiemIdNho = ticketRepository.saveAndFlush(bangThoiDiemIdNho);

        Ticket bangThoiDiemIdLon = new Ticket();
        bangThoiDiemIdLon.setCustomerEmail("test3@example.com");
        bangThoiDiemIdLon.setSubject("Ticket cung gio id lon");
        bangThoiDiemIdLon.setBody("Noi dung 3");
        bangThoiDiemIdLon.setPriority("MEDIUM");
        bangThoiDiemIdLon.setStatus("OPEN");
        bangThoiDiemIdLon.setCreatedAt(cungThoiDiem);
        bangThoiDiemIdLon = ticketRepository.saveAndFlush(bangThoiDiemIdLon);

        MvcResult res = mvc.perform(get("/api/tickets").param("page", "0").param("size", "50"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode content = objectMapper.readTree(res.getResponse().getContentAsString()).get("content");
        assertTrue(content.size() >= 3);
        assertEquals(bangThoiDiemIdLon.getId(), content.get(0).get("id").asLong());
        assertEquals(bangThoiDiemIdNho.getId(), content.get(1).get("id").asLong());
        assertEquals(cuHon.getId(), content.get(2).get("id").asLong());

        for (int i = 0; i < content.size() - 1; i++) {
            LocalDateTime t1 = LocalDateTime.parse(content.get(i).get("createdAt").asText());
            LocalDateTime t2 = LocalDateTime.parse(content.get(i + 1).get("createdAt").asText());
            assertTrue(!t1.isBefore(t2), "createdAt phải giảm dần");
            if (t1.equals(t2)) {
                long id1 = content.get(i).get("id").asLong();
                long id2 = content.get(i + 1).get("id").asLong();
                assertTrue(id1 > id2, "createdAt bằng nhau thì id phải giảm dần");
            }
        }
    }

    @Test
    void b2_khongChoPhepChuyenTrucTiepTuOpenSangClosed() throws Exception {
        long id = taoTicketMoi("open.closed@example.com", "Test B2");

        mvc.perform(patch("/api/tickets/{id}/status", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"CLOSED\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("INVALID_TRANSITION"));
    }

    @Test
    void b3_chuyenSangResolvedPhaiGhiResolvedAtVaMoLaiThiXoa() throws Exception {
        long id = taoTicketMoi("resolved.at@example.com", "Test B3");

        mvc.perform(patch("/api/tickets/{id}/status", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"IN_PROGRESS\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.resolvedAt").value(nullValue()));

        MvcResult resolvedRes = mvc.perform(patch("/api/tickets/{id}/status", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"RESOLVED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESOLVED"))
                .andExpect(jsonPath("$.resolvedAt").value(notNullValue()))
                .andReturn();

        String resolvedAtStr = objectMapper.readTree(resolvedRes.getResponse().getContentAsString())
                .get("resolvedAt").asText();

        // Mở lại về IN_PROGRESS thì resolvedAt về null
        mvc.perform(patch("/api/tickets/{id}/status", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"IN_PROGRESS\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.resolvedAt").value(nullValue()));

        // Chuyển lại RESOLVED -> CLOSED giữ nguyên resolvedAt đã ghi lúc RESOLVED
        MvcResult reResolvedRes = mvc.perform(patch("/api/tickets/{id}/status", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"RESOLVED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resolvedAt").value(notNullValue()))
                .andReturn();

        String resolvedAtLan2 = objectMapper.readTree(reResolvedRes.getResponse().getContentAsString())
                .get("resolvedAt").asText();
        assertTrue(!resolvedAtStr.isBlank() && !resolvedAtLan2.isBlank());

        mvc.perform(patch("/api/tickets/{id}/status", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"CLOSED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"))
                .andExpect(jsonPath("$.resolvedAt").value(resolvedAtLan2));
    }

    private long taoTicketMoi(String email, String subject) throws Exception {
        String body = objectMapper.writeValueAsString(java.util.Map.of(
                "customerEmail", email,
                "subject", subject,
                "body", "Chi tiết vấn đề",
                "priority", "MEDIUM"));
        MvcResult res = mvc.perform(post("/api/tickets")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asLong();
    }
}
