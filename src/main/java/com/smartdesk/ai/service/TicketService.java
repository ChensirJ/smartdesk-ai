package com.smartdesk.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.smartdesk.ai.dto.TicketCreateRequest;
import com.smartdesk.ai.entity.SupportTicket;
import com.smartdesk.ai.mapper.SupportTicketMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

@Service
@RequiredArgsConstructor
public class TicketService {

    private final SupportTicketMapper ticketMapper;

    public SupportTicket createTicket(TicketCreateRequest req) {
        String ticketNo = "TK-" + LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMM"))
                + String.format("%04d", ThreadLocalRandom.current().nextInt(1000, 9999));
        SupportTicket ticket = SupportTicket.builder()
                .ticketNo(ticketNo)
                .userId(req.getUserId() == null || req.getUserId().isBlank() ? "demo-user" : req.getUserId())
                .title(req.getTitle())
                .description(req.getDescription())
                .category(req.getCategory() == null || req.getCategory().isBlank() ? "IT_SUPPORT" : req.getCategory().toUpperCase())
                .priority(req.getPriority() == null || req.getPriority().isBlank() ? "MEDIUM" : req.getPriority().toUpperCase())
                .status("OPEN")
                .assignee(assignTeam(req.getCategory()))
                .build();
        ticketMapper.insert(ticket);
        return ticket;
    }

    public SupportTicket findByTicketNo(String ticketNo) {
        return ticketMapper.selectOne(
                new LambdaQueryWrapper<SupportTicket>().eq(SupportTicket::getTicketNo, ticketNo.trim().toUpperCase())
        );
    }

    public List<SupportTicket> listTickets(String status) {
        LambdaQueryWrapper<SupportTicket> wrapper = new LambdaQueryWrapper<SupportTicket>()
                .orderByDesc(SupportTicket::getCreatedAt);
        if (status != null && !status.isBlank() && !"ALL".equalsIgnoreCase(status)) {
            wrapper.eq(SupportTicket::getStatus, status.toUpperCase());
        }
        return ticketMapper.selectList(wrapper);
    }

    public SupportTicket updateStatus(String ticketNo, String status) {
        SupportTicket ticket = findByTicketNo(ticketNo);
        if (ticket == null) {
            throw new IllegalArgumentException("工单不存在: " + ticketNo);
        }
        ticket.setStatus(status.toUpperCase());
        ticketMapper.updateById(ticket);
        return ticket;
    }

    private String assignTeam(String category) {
        if (category == null) {
            return "张工-IT值班组";
        }
        return switch (category.toUpperCase()) {
            case "NETWORK" -> "张工-运维组";
            case "ACCESS" -> "李工-DBA/安全组";
            case "FINANCE_SYS" -> "王工-财务研发";
            default -> "赵工-IT支持组";
        };
    }
}
