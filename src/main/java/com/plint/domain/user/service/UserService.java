package com.plint.domain.user.service;

import java.util.ArrayList;
import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.user.dto.MeResponse;
import com.plint.domain.user.dto.MeTeamResponse;
import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.domain.user.repository.UserTeamQueryRepository;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;
import com.plint.global.security.PlintOperator;

@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;
    private final UserTeamQueryRepository userTeamQueryRepository;
    private final AccountService accountService;

    @Transactional(readOnly = true)
    public MeResponse getMe(Long userId) {
        // 토큰은 유효한데 회원이 없으면(탈퇴 등) 다시 로그인하게 401
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.COMMON_401_UNAUTHORIZED));

        List<String> loginMethods = new ArrayList<>();
        if (user.getPasswordHash() != null) {
            loginMethods.add("PASSWORD");
        }
        if (user.getGoogleSub() != null) {
            loginMethods.add("GOOGLE");
        }

        List<MeTeamResponse> teams = userTeamQueryRepository.findMemberships(userId).stream()
                .map(MeTeamResponse::from)
                .toList();
        return new MeResponse(user.getId(), user.getName(), user.getEmail(),
                accountService.profileImageUrl(userId), loginMethods, teams,
                userTeamQueryRepository.countUnreadNotifications(userId), PlintOperator.is(user.getEmail()));
    }
}
