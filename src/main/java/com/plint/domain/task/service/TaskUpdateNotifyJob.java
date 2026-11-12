package com.plint.domain.task.service;

import java.util.LinkedHashMap;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.plint.domain.notification.repository.NotificationRepository;
import com.plint.domain.task.repository.TaskRepository;
import com.plint.domain.task.repository.TaskRepository.Row;
import com.plint.domain.task.repository.TaskUpdateRepository;
import com.plint.domain.task.repository.TaskUpdateRepository.BatchRow;
import com.plint.domain.task.repository.TaskUpdateRepository.ItemRow;

/**
 * 적용하고 되돌릴 수 있는 시간(5초)이 지난 갱신안의 알림을 한 번만 보냄 (1초마다).
 * 새 태스크 담당자에게 TASK_ASSIGNED, 바뀌거나 취소된 태스크 담당자에게 REQ_CHANGED_ON_TASK. 적용한 본인은 빼고 보냄
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TaskUpdateNotifyJob {

    private final TaskUpdateRepository taskUpdateRepository;
    private final TaskRepository taskRepository;
    private final NotificationRepository notificationRepository;

    @Scheduled(fixedDelay = 1000)
    @Transactional
    public void notifyApplied() {
        for (Long batchId : taskUpdateRepository.claimToNotify()) {
            BatchRow batch = taskUpdateRepository.findBatch(batchId).orElseThrow();
            int sent = 0;
            for (ItemRow item : taskUpdateRepository.items(batchId)) {
                if (!"APPLIED".equals(item.status())
                        || !(item.proposed().get(TaskUpdateService.UNDO) instanceof Map<?, ?> undo)) {
                    continue;
                }
                Long actorId = undo.get("appliedBy") instanceof Number n ? n.longValue() : null;
                String action = (String) item.proposed().get(TaskUpdateService.ACTION);
                if (undo.get("created") instanceof Number created) {
                    sent += send(taskRepository.find(created.longValue()).orElse(null), actorId, "TASK_ASSIGNED",
                            null);
                } else if (!"KEEP".equals(action) && item.taskId() != null) {
                    sent += send(taskRepository.find(item.taskId()).orElse(null), actorId, "REQ_CHANGED_ON_TASK",
                            item.changeType());
                }
                Map<String, Object> proposed = new LinkedHashMap<>(item.proposed());
                proposed.remove(TaskUpdateService.UNDO);
                taskUpdateRepository.updateItem(item.itemId(), item.taskId(), proposed, item.status());
            }
            log.info("태스크 갱신안 적용 알림: batchId={} projectId={} sent={}", batchId, batch.projectId(), sent);
        }
    }

    private int send(Row task, Long actorId, String type, String change) {
        if (task == null || task.assigneeId() == null || task.assigneeId().equals(actorId)) {
            return 0;
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("taskId", task.taskId());
        payload.put("label", task.label());
        payload.put("title", task.title());
        payload.put("projectId", task.projectId());
        if (change != null) {
            payload.put("change", change);
        }
        notificationRepository.save(task.assigneeId(), task.teamId(), type, payload);
        return 1;
    }
}
