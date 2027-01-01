package com.daquv.quvi.dto.sl;

import com.daquv.quvi.entity.SlReviewVerdict;

public record SlReviewRequest(SlReviewVerdict verdict, String comment) {
}
