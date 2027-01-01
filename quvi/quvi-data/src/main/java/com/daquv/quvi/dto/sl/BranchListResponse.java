package com.daquv.quvi.dto.sl;

import com.daquv.quvi.entity.LayerVersion;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BranchListResponse {
    private LayerVersion main;
    private List<LayerVersion> branches;
}
