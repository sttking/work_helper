package com.daquv.quvi.service.approval;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.approval.CustomRoleMemberView;
import com.daquv.quvi.dto.approval.CustomRoleView;
import com.daquv.quvi.entity.CustomRole;
import com.daquv.quvi.entity.CustomRoleMember;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.CustomRoleMemberRepository;
import com.daquv.quvi.repository.CustomRoleRepository;
import com.daquv.quvi.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Custom Role 의 읽기 — 이름·설명·구성원. 만들고 고치고 주는 일은 quring 이 한다. Custom Role 은 그 자체로 아무것도 열지 않는다 — 이
 * 서비스는 어떤 화면·endpoint·도구도 이 역할로 열고 닫지 않는다.
 */
@Service
@RequiredArgsConstructor
public class CustomRoleService {

    private final CustomRoleRepository roleRepository;
    private final CustomRoleMemberRepository memberRepository;
    private final UserRepository userRepository;

    @Transactional(readOnly = true)
    public List<CustomRoleView> list() {
        requireReader();
        List<CustomRole> roles = roleRepository.findAllByOrderByRoleNmAsc();
        Map<Long, Long> holders = memberRepository
                .findByCustomRoleIdIn(roles.stream().map(CustomRole::getCustomRoleId).toList()).stream()
                .collect(Collectors.groupingBy(CustomRoleMember::getCustomRoleId, Collectors.counting()));
        return roles.stream().map(r -> view(r, holders.getOrDefault(r.getCustomRoleId(), 0L))).toList();
    }

    @Transactional(readOnly = true)
    public List<CustomRoleMemberView> members(Long customRoleId) {
        requireReader();
        require(customRoleId);
        List<CustomRoleMember> rows = memberRepository.findByCustomRoleIdOrderByUserIdAsc(customRoleId);
        Map<String, User> users = userRepository.findAllLiveById(rows.stream().map(CustomRoleMember::getUserId).toList())
                .stream().collect(Collectors.toMap(User::getUserId, u -> u));
        return rows.stream()
                .map(m -> new CustomRoleMemberView(m.getUserId(),
                        users.containsKey(m.getUserId()) ? users.get(m.getUserId()).getUserNm() : m.getUserId()))
                .toList();
    }

    private static CustomRoleView view(CustomRole role, long holders) {
        return new CustomRoleView(role.getCustomRoleId(), role.getRoleNm(), role.getDescription(), holders);
    }

    private CustomRole require(Long customRoleId) {
        return roleRepository.findById(customRoleId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
    }

    // 읽기는 Approval Rule 의 승인할 사람을 고르는 Universe Admin 도 한다.
    private static void requireReader() {
        AuthContext.requireAnyRole(QuviRole.ACCESS_ADMIN, QuviRole.UNIVERSE_ADMIN, QuviRole.SYSTEM_ADMIN);
    }
}
