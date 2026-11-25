package com.plint.domain.team.service;

import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import com.plint.domain.invite.repository.TeamInviteRepository;
import com.plint.domain.team.dto.TeamCreateNext;
import com.plint.domain.team.dto.TeamCreateRequest;
import com.plint.domain.team.dto.TeamCreateResponse;
import com.plint.domain.team.dto.TeamResponse;
import com.plint.domain.team.dto.TeamUpdateResponse;
import com.plint.domain.team.entity.Team;
import com.plint.domain.team.entity.TeamMember;
import com.plint.domain.team.entity.TeamMemberStatus;
import com.plint.domain.team.repository.TeamMemberRepository;
import com.plint.domain.team.repository.TeamRepository;
import com.plint.domain.user.entity.User;
import com.plint.domain.user.repository.UserRepository;
import com.plint.global.auth.Job;
import com.plint.global.auth.TeamPermission;
import com.plint.global.error.BusinessException;
import com.plint.global.error.ErrorCode;

@Service
@RequiredArgsConstructor
public class TeamService {

    private static final String OWNER_ROLE = "OWNER";
    private static final int MAX_NAME_LENGTH = 50;

    private final TeamRepository teamRepository;
    private final TeamMemberRepository teamMemberRepository;
    private final UserRepository userRepository;
    private final TeamPermission teamPermission;
    private final TeamInviteRepository teamInviteRepository;

    /**
     * 만든 사람이 대표 관리자로 합류. 이름을 비우면 "이름의 팀", 직무를 비우면 기획
     */
    @Transactional
    public TeamCreateResponse create(Long userId, TeamCreateRequest request) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.COMMON_401_UNAUTHORIZED));
        String name = StringUtils.hasText(request.name())
                ? request.name().trim()
                : defaultName(user.getName());
        Set<Job> jobs = request.jobs() == null || request.jobs().isEmpty()
                ? EnumSet.of(Job.PLANNER)
                : EnumSet.copyOf(request.jobs());

        String emailDomain = TeamEmailDomain.normalize(request.emailDomain());

        Team team = new Team(name, emailDomain);
        if (!name.equals(defaultName(user.getName()))) {
            team.markNamed();
        }
        team = teamRepository.save(team);
        TeamMember owner = teamMemberRepository.save(
                TeamMember.owner(team.getId(), userId, jobs, LocalDateTime.now()));
        TeamCreateNext next = request.next() == null ? TeamCreateNext.UPLOAD_DOCUMENT : request.next();
        return new TeamCreateResponse(team.getId(), team.getName(), team.getEmailDomain(), owner.getId(), OWNER_ROLE, next);
    }

    @Transactional(readOnly = true)
    public TeamResponse get(Long userId, Long teamId) {
        teamPermission.requireMember(userId, teamId);
        Team team = findTeam(teamId);
        return new TeamResponse(team.getId(), team.getName(), team.getLogoUrl(), team.getEmailDomain(),
                teamMemberRepository.countByTeamIdAndStatus(teamId, TeamMemberStatus.ACTIVE));
    }

    /**
     * 보낸 칸만 바꿈. emailDomain을 빈 값으로 보내면 도메인을 비움 (메일 없이 만든 링크 초대는 취소).
     * 로고 파일 업로드는 파일 저장소(S3)가 준비되면 추가
     */
    @Transactional
    public TeamUpdateResponse update(Long userId, Long teamId, String name, MultipartFile logo, Boolean removeLogo,
                                     String emailDomain) {
        teamPermission.requireOwner(userId, teamId);
        if (logo != null && !logo.isEmpty()) {
            throw new BusinessException(ErrorCode.TEAM_400_LOGO_UPLOAD_NOT_SUPPORTED);
        }
        Team team = findTeam(teamId);
        if (name != null) {
            String trimmed = name.trim();
            if (trimmed.isEmpty() || trimmed.length() > MAX_NAME_LENGTH) {
                throw new BusinessException(ErrorCode.COMMON_400_VALIDATION, "팀 이름은 1~50자로 써 주세요.");
            }
            team.rename(trimmed);
            String ownerName = userRepository.findById(userId).map(User::getName).orElse(null);
            if (ownerName == null || !trimmed.equals(defaultName(ownerName))) {
                team.markNamed();
            }
        }
        if (Boolean.TRUE.equals(removeLogo)) {
            team.removeLogo();
        }
        if (emailDomain != null) {
            String domain = TeamEmailDomain.normalize(emailDomain);
            team.changeEmailDomain(domain);
            if (domain == null) {
                teamInviteRepository.cancelLinkInvites(teamId);
            }
        }
        return new TeamUpdateResponse(team.getId(), team.getName(), team.getLogoUrl(), team.getEmailDomain());
    }

    /**
     * "이름의 팀". 회원 이름은 50자까지라 붙이면 넘칠 수 있어 이름을 줄여 50자 안에 맞춤
     */
    public static String defaultName(String userName) {
        String suffix = "의 팀";
        int maxNameLength = MAX_NAME_LENGTH - suffix.length();
        if (userName.codePointCount(0, userName.length()) <= maxNameLength) {
            return userName + suffix;
        }
        String shortened = userName.substring(0, userName.offsetByCodePoints(0, maxNameLength - 1));
        return shortened + "…" + suffix;
    }

    private Team findTeam(Long teamId) {
        // 권한 확인을 통과했으면 팀은 있음
        return teamRepository.findById(teamId)
                .orElseThrow(() -> new BusinessException(ErrorCode.TEAM_403_NOT_MEMBER));
    }
}
