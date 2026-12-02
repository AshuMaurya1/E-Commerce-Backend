package com.shopsphere.audit;

import com.shopsphere.auth.UserPrincipal;
import com.shopsphere.common.PagedResponse;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuditLogService {

    private final AuditLogRepository auditLogRepository;

    public AuditLogService(AuditLogRepository auditLogRepository) {
        this.auditLogRepository = auditLogRepository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordSuccess(
            UserPrincipal actor,
            String actionType,
            Long targetUserId,
            String targetEmail,
            String details
    ) {
        save(actor, actionType, targetUserId, targetEmail, AuditOutcome.SUCCESS, details);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailure(
            UserPrincipal actor,
            String actionType,
            Long targetUserId,
            String targetEmail,
            String details
    ) {
        save(actor, actionType, targetUserId, targetEmail, AuditOutcome.FAILURE, details);
    }

    private void save(
            UserPrincipal actor,
            String actionType,
            Long targetUserId,
            String targetEmail,
            AuditOutcome outcome,
            String details
    ) {
        AuditLog log = new AuditLog();
        if (actor != null) {
            log.setActorUserId(actor.getId());
            log.setActorEmail(actor.getEmail());
            log.setActorRole(actor.getRole().name());
        } else {
            log.setActorRole("SYSTEM");
        }
        log.setActionType(actionType);
        log.setTargetUserId(targetUserId);
        log.setTargetEmail(targetEmail);
        log.setOutcome(outcome);
        if (details != null && details.length() > 500) {
            log.setDetails(details.substring(0, 500));
        } else {
            log.setDetails(details);
        }
        auditLogRepository.save(log);
    }

    @Transactional(readOnly = true)
    public PagedResponse<AuditLog> listLogs(String actionType, Pageable pageable) {
        Page<AuditLog> page = (actionType != null && !actionType.isBlank())
                ? auditLogRepository.findByActionTypeOrderByCreatedAtDesc(actionType.trim(), pageable)
                : auditLogRepository.findAllByOrderByCreatedAtDesc(pageable);
        return PagedResponse.from(page);
    }
}
