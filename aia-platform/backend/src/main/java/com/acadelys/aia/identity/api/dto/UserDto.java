package com.acadelys.aia.identity.api.dto;

import com.acadelys.aia.identity.domain.User;

/**
 * Safe user representation: public ULID and profile fields only — never the
 * password hash, token data or internal ids.
 *
 * @param id       public ULID
 * @param email    normalized email
 * @param fullName display name
 * @param status   account status
 */
public record UserDto(String id, String email, String fullName, String status) {

    public static UserDto from(User user) {
        return new UserDto(user.getPublicId(), user.getEmail(), user.getFullName(), user.getStatus().name());
    }
}
