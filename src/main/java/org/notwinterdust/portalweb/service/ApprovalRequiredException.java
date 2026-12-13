package org.notwinterdust.portalweb.service;

public final class ApprovalRequiredException extends RuntimeException {
    private final String approvalId;

    public ApprovalRequiredException(String approvalId, String action) {
        super("A second admin must approve " + action);
        this.approvalId = approvalId;
    }

    public String approvalId() {
        return approvalId;
    }
}
