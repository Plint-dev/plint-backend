package com.plint.aicost;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * 측정용 샘플 기획서 3개 (짧음 · 보통 · 김). 처음 한 번만 Haiku로 만들고 파일로 저장해 다음부터 그대로 씀.
 * 충돌을 일부러 몇 개 심어 두어 판정이 잡아내는지도 함께 봄
 */
final class SampleDocs {

    static final Path DIR = Path.of("src/test/resources/ai-cost/samples");

    record Section(String title, int chars, String mustInclude) {
        Section(String title, int chars) {
            this(title, chars, null);
        }
    }

    record Outline(String id, String title, List<Section> sections, List<String> plantedConflicts) {
    }

    static final List<Outline> OUTLINES = List.of(
            new Outline("short", "동네 반찬가게 픽업 예약 앱 기획서 (약 5쪽)", List.of(
                    new Section("1. 서비스 개요 · 회원가입 · 로그인", 1700),
                    new Section("2. 반찬 주문 · 결제 · 취소", 1700,
                            "결제한 주문은 픽업 2시간 전까지 앱에서 무료로 취소할 수 있다."),
                    new Section("3. 가게 사장님 화면 (주문 접수 · 품절 · 정산)", 1700,
                            "결제가 끝난 주문은 손님이 취소할 수 없고, 사장님만 취소할 수 있다.")),
                    List.of("손님 취소 가능(픽업 2시간 전) vs 결제 후 손님 취소 불가")),

            new Outline("medium", "사내 회의실 예약 · 출입 관리 서비스 기획서 (약 20쪽)", List.of(
                    new Section("1. 서비스 개요 · 목표 · 용어", 2200),
                    new Section("2. 회원 · 권한 (직원 · 팀장 · 관리자 · 게스트)", 2200,
                            "게스트 계정은 회의실 목록 조회만 할 수 있고 예약은 할 수 없다."),
                    new Section("3. 회의실 검색 · 필터 · 상세", 2200),
                    new Section("4. 예약 만들기 · 반복 예약", 2200,
                            "한 번 예약할 때 최대 4시간까지 잡을 수 있다."),
                    new Section("5. 예약 변경 · 취소 · 노쇼 처리", 2200),
                    new Section("6. 출입 (QR 체크인 · 자동 반납)", 2200,
                            "회의 시작 15분 전에 체크인 안내 알림을 보낸다."),
                    new Section("7. 알림 (앱 푸시 · 메일 · 메신저)", 2200,
                            "회의 시작 10분 전에 참석자 전원에게 알림을 보낸다. 게스트도 초대받은 회의는 직접 예약하고 변경할 수 있다."),
                    new Section("8. 관리자 화면 (회의실 등록 · 운영 시간 · 예외 일정)", 2200,
                            "관리자는 예약 최대 시간을 정할 수 있으며 기본값은 8시간이다."),
                    new Section("9. 통계 · 운영 정책 · 개인정보", 2200)),
                    List.of("게스트 예약 불가 vs 게스트 예약 · 변경 가능",
                            "예약 최대 4시간 vs 기본값 8시간",
                            "시작 15분 전 알림 vs 10분 전 알림")),

            new Outline("long", "온라인 클래스 플랫폼 (강사 · 수강생 · 운영자) 기획서 (약 50쪽)", List.of(
                    new Section("1. 서비스 개요 · 목표 지표", 2300),
                    new Section("2. 회원가입 · 로그인 · 본인 인증", 2300),
                    new Section("3. 회원 유형 · 권한 (수강생 · 강사 · 운영자)", 2300),
                    new Section("4. 강사 신청 · 심사", 2300, "강사 심사는 신청 후 영업일 기준 3일 안에 끝낸다."),
                    new Section("5. 클래스 개설 · 커리큘럼 편집", 2300),
                    new Section("6. 영상 업로드 · 인코딩 · 저작권 보호", 2300, "영상 하나는 최대 2GB까지 올릴 수 있다."),
                    new Section("7. 클래스 탐색 · 검색 · 추천", 2300),
                    new Section("8. 클래스 상세 페이지", 2300),
                    new Section("9. 장바구니 · 쿠폰", 2300, "쿠폰은 주문 하나에 한 장만 쓸 수 있다."),
                    new Section("10. 결제 · 영수증", 2300),
                    new Section("11. 환불 정책", 2300, "수강 시작 후 7일 안이고 진도율 10% 미만이면 전액 환불한다."),
                    new Section("12. 수강 · 진도 · 이어보기", 2300),
                    new Section("13. 과제 · 피드백", 2300),
                    new Section("14. 질문 · 답변 게시판", 2300, "강사는 질문에 48시간 안에 답변해야 한다."),
                    new Section("15. 수료증", 2300, "진도율 80% 이상이면 수료증을 발급한다."),
                    new Section("16. 리뷰 · 평점", 2300),
                    new Section("17. 알림", 2300, "강사 답변 기한은 질문 등록 후 24시간이며, 넘기면 운영자에게 알린다."),
                    new Section("18. 강사 정산", 2300),
                    new Section("19. 운영자 화면 (회원 · 클래스 · 신고 관리)", 2300,
                            "환불은 결제 후 14일 안이면 진도와 상관없이 전액 환불한다."),
                    new Section("20. 프로모션 · 이벤트", 2300, "이벤트 쿠폰은 일반 쿠폰과 한 주문에 함께 쓸 수 있다."),
                    new Section("21. 수료 · 학습 리포트", 2300, "수료 기준은 진도율 90% 이상이며 과제를 모두 제출해야 한다."),
                    new Section("22. 비기능 요구사항 (성능 · 보안 · 개인정보 · 장애 대응)", 2300,
                            "영상 업로드는 파일 하나에 1GB를 넘을 수 없다.")),
                    List.of("환불 7일 · 진도 10% 미만 vs 14일 · 진도 무관",
                            "쿠폰 한 장만 vs 이벤트 쿠폰과 함께 사용",
                            "강사 답변 48시간 vs 24시간",
                            "수료 진도 80% vs 90% + 과제",
                            "영상 최대 2GB vs 1GB")));

    private SampleDocs() {
    }

    static String load(Outline outline, AiClients ai) throws Exception {
        Path file = DIR.resolve(outline.id() + ".md");
        if (Files.exists(file)) {
            return Files.readString(file);
        }
        String doc = generate(outline, ai);
        Files.createDirectories(DIR);
        Files.writeString(file, doc);
        return doc;
    }

    private static String generate(Outline outline, AiClients ai) throws Exception {
        String toc = String.join("\n", outline.sections().stream().map(Section::title).toList());
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<String>> parts = new ArrayList<>();
            for (Section section : outline.sections()) {
                String request = """
                        기획서 제목: %s
                        전체 목차:
                        %s

                        이번에 쓸 섹션: %s
                        분량: 공백 포함 약 %d자
                        %s
                        """.formatted(outline.title(), toc, section.title(), section.chars(),
                        section.mustInclude() == null ? ""
                                : "다음 문장의 내용을 섹션 안에 자연스럽게 그대로 포함할 것: " + section.mustInclude());
                parts.add(pool.submit(() -> ai.ask("sample", Prompts.SAMPLE_WRITER, request, false, 6000)));
            }
            StringBuilder doc = new StringBuilder("# " + outline.title() + "\n\n");
            for (Future<String> part : parts) {
                doc.append(part.get().strip()).append("\n\n");
            }
            return doc.toString();
        } finally {
            pool.shutdown();
        }
    }
}
