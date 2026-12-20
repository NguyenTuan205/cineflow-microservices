import { AlertTriangle } from 'lucide-react';
import { Button } from '../ui/Button';
import { Modal } from '../ui/Modal';

export interface ConfirmDeleteModalProps {
  open: boolean;
  onClose: () => void;
  onConfirm: () => void;
  title: string;
  itemLabel: string;
  cascadeWarning?: string;
  confirmLabel?: string;
  deleting?: boolean;
}

export function ConfirmDeleteModal({
  open,
  onClose,
  onConfirm,
  title,
  itemLabel,
  cascadeWarning,
  confirmLabel = 'Delete',
  deleting = false,
}: ConfirmDeleteModalProps) {
  return (
    <Modal
      open={open}
      onClose={deleting ? () => {} : onClose}
      title={title}
      footer={
        <>
          <Button variant="ghost" onClick={onClose} disabled={deleting}>
            Cancel
          </Button>
          <Button variant="destructive" onClick={onConfirm} loading={deleting}>
            {confirmLabel}
          </Button>
        </>
      }
    >
      <div className="space-y-3">
        <p className="text-sm text-[var(--text-secondary)]">
          Are you sure you want to delete{' '}
          <span className="font-medium text-[var(--text-primary)]">{itemLabel}</span>? This action
          cannot be undone.
        </p>

        {cascadeWarning && (
          <div
            role="note"
            className="flex items-start gap-2.5 rounded-lg border border-[var(--status-danger)] bg-[var(--status-danger-soft)] px-3.5 py-2.5 text-xs text-[var(--status-danger)]"
          >
            <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" strokeWidth={1.75} aria-hidden="true" />
            <span>{cascadeWarning}</span>
          </div>
        )}
      </div>
    </Modal>
  );
}
