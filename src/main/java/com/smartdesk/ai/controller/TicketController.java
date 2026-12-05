package com.smartdesk.ai.controller;

import com.smartdesk.ai.common.ApiResponse;
import com.smartdesk.ai.dto.TicketCreateRequest;
import com.smartdesk.ai.entity.SupportTicket;
import com.smartdesk.ai.service.TicketService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/tickets")
@RequiredArgsConstructor
@Tag(name = "企业 IT/客服工单接口")
public class TicketController {

    private final TicketService ticketService;

    @Operation(summary = "查询工单列表")
    @GetMapping
    public ApiResponse<List<SupportTicket>> list(@RequestParam(defaultValue = "ALL") String status) {
        return ApiResponse.ok(ticketService.listTickets(status));
    }

    @Operation(summary = "手动创建工单")
    @PostMapping
    public ApiResponse<SupportTicket> create(@Valid @RequestBody TicketCreateRequest req) {
        return ApiResponse.ok(ticketService.createTicket(req));
    }

    @Operation(summary = "更新工单状态")
    @PatchMapping("/{ticketNo}/status")
    public ApiResponse<SupportTicket> updateStatus(@PathVariable String ticketNo, @RequestParam String status) {
        return ApiResponse.ok(ticketService.updateStatus(ticketNo, status));
    }
}
