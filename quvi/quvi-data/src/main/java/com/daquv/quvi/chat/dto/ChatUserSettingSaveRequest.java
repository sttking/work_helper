package com.daquv.quvi.chat.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record ChatUserSettingSaveRequest(@NotBlank @Size(max = 100) String key,
                                         @NotNull @Size(max = 255) String value) {
}
