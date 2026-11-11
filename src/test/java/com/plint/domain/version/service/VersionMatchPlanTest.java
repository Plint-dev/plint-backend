package com.plint.domain.version.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.plint.domain.document.repository.DocumentChunkRepository.ChunkText;
import com.plint.domain.version.repository.VersionMatchRepository.Revision;
import com.plint.domain.version.service.VersionMatchPlan.Carry;
import com.plint.domain.version.service.VersionMatchPlan.Pairing;

class VersionMatchPlanTest {

    @Test
    void 안_바뀐_문단의_요구사항은_위치만_옮기고_바뀐_문단만_다시_뽑는다() {
        List<ChunkText> oldChunks = List.of(
                new ChunkText(1, "앱 > 1. 개요", "반찬 픽업 앱이다.", 0, 10),
                new ChunkText(2, "앱 > 2. 주문", "2시간 전까지 취소", 10, 20));
        List<ChunkText> newChunks = List.of(
                new ChunkText(1, "앱 > 1. 개요", "반찬 픽업 앱이다.", 0, 10),
                new ChunkText(2, "앱 > 3. 알림", "새 알림", 10, 15),
                new ChunkText(3, "앱 > 2. 주문", "2시간 전까지 취소", 15, 25));
        Revision inOverview = revision(1, 2, 5);
        Revision inOrder = revision(2, 12, 18);
        Revision acrossChunks = revision(3, 8, 12);
        Revision noPosition = revision(4, null, null);

        Carry carry = VersionMatchPlan.carry(oldChunks, newChunks,
                List.of(inOverview, inOrder, acrossChunks, noPosition));

        assertThat(carry.carried()).hasSize(3);
        assertThat(carry.carried().get(0).revision()).isEqualTo(inOverview);
        assertThat(carry.carried().get(0).start()).isEqualTo(2);
        // 앞에 새 문단이 끼어 5만큼 밀림
        assertThat(carry.carried().get(1).revision()).isEqualTo(inOrder);
        assertThat(carry.carried().get(1).start()).isEqualTo(17);
        assertThat(carry.carried().get(1).end()).isEqualTo(23);
        // 위치가 없는 문장은 찾을 수 없으므로 그대로 옮김 (지운 것으로 보지 않음)
        assertThat(carry.carried().get(2).revision()).isEqualTo(noPosition);
        assertThat(carry.carried().get(2).start()).isNull();
        assertThat(carry.changedChunks()).containsExactly(2);
        // 두 문단에 걸쳤는데 문단마다 밀린 양이 다르면 다시 짝지음
        assertThat(carry.oldPool()).containsExactly(acrossChunks);
    }

    @Test
    void 두_문단에_걸친_요구사항도_둘_다_안_바뀌고_같이_밀렸으면_옮긴다() {
        List<ChunkText> oldChunks = List.of(
                new ChunkText(1, "앱 > 2. 주문", "가", 0, 10),
                new ChunkText(2, "앱 > 2. 주문", "나", 10, 20));
        List<ChunkText> newChunks = List.of(
                new ChunkText(1, "앱 > 1. 개요", "새 소개", 0, 5),
                new ChunkText(2, "앱 > 2. 주문", "가", 5, 15),
                new ChunkText(3, "앱 > 2. 주문", "나", 15, 25));

        Carry carry = VersionMatchPlan.carry(oldChunks, newChunks, List.of(revision(1, 8, 12)));

        assertThat(carry.carried()).hasSize(1);
        assertThat(carry.carried().getFirst().start()).isEqualTo(13);
        assertThat(carry.carried().getFirst().end()).isEqualTo(17);
        assertThat(carry.oldPool()).isEmpty();
    }

    @Test
    void 앞뒤_공백만_달라도_위치가_어긋나므로_다시_뽑는다() {
        Carry carry = VersionMatchPlan.carry(
                List.of(new ChunkText(1, "앱 > 2. 주문", "  가입은 14세 이상", 0, 12)),
                List.of(new ChunkText(1, "앱 > 2. 주문", "가입은 14세 이상", 0, 10)),
                List.of(revision(1, 2, 12)));

        assertThat(carry.carried()).isEmpty();
        assertThat(carry.changedChunks()).containsExactly(1);
    }

    @Test
    void 같은_섹션이라도_글이_바뀌면_다시_뽑는다() {
        Carry carry = VersionMatchPlan.carry(
                List.of(new ChunkText(1, "앱 > 2. 주문", "2시간 전까지 취소", 0, 10)),
                List.of(new ChunkText(1, "앱 > 2. 주문", "1시간 전까지 취소", 0, 10)),
                List.of(revision(1, 0, 10)));

        assertThat(carry.carried()).isEmpty();
        assertThat(carry.changedChunks()).containsExactly(1);
        assertThat(carry.oldPool()).hasSize(1);
    }

    @Test
    void 유사도_높은_짝부터_1대1로_잇고_기준_미만은_잇지_않는다() {
        float[] order = vector(1, 0, 0);
        float[] orderEdited = vector(1, 0.1f, 0);
        float[] member = vector(0, 0, 1);
        float[] notice = vector(0, 1, 0);

        Pairing pairing = VersionMatchPlan.pair(List.of(order, member), List.of(notice, orderEdited));

        assertThat(pairing.pairs()).hasSize(1);
        assertThat(pairing.pairs().getFirst().oldIndex()).isZero();
        assertThat(pairing.pairs().getFirst().newIndex()).isEqualTo(1);
        assertThat(pairing.pairs().getFirst().similarity()).isGreaterThan(VersionMatchPlan.SAME_THRESHOLD);
        assertThat(pairing.unpairedOld()).containsExactly(1);
        assertThat(pairing.unpairedNew()).containsExactly(0);
    }

    @Test
    void 한_옛_문장에_새_문장_둘이_비슷하면_더_비슷한_쪽만_잇는다() {
        float[] old = vector(1, 0, 0);

        Pairing pairing = VersionMatchPlan.pair(List.of(old), List.of(vector(1, 0.5f, 0), vector(1, 0.1f, 0)));

        assertThat(pairing.pairs()).hasSize(1);
        assertThat(pairing.pairs().getFirst().newIndex()).isEqualTo(1);
        assertThat(pairing.unpairedNew()).containsExactly(0);
    }

    private static Revision revision(long id, Integer start, Integer end) {
        return new Revision(id, id, (int) id, "요구사항 " + id, "섹션", start, end, vector(1, 0, 0));
    }

    private static float[] vector(float... values) {
        return values;
    }
}
