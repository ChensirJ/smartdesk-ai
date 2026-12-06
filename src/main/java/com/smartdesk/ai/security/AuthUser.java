package com.smartdesk.ai.security;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuthUser {
    private String username;
    private String displayName;
    private String role;       // ADMIN | USER
    private String department; // ALL | R&D | FINANCE

    public boolean isAdmin() {
        return "ADMIN".equalsIgnoreCase(role);
    }
}
