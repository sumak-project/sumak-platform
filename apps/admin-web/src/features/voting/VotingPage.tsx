import { useCallback, useEffect, useState } from 'react';
import { useI18n } from '../../i18n/I18nContext';
import { Button } from '../../ui/atoms/Button';
import { Chip } from '../../ui/atoms/Chip';
import { Spinner } from '../../ui/atoms/Spinner';
import { Card } from '../../ui/molecules/Card';
import { ConfirmDialog } from '../../ui/molecules/ConfirmDialog';
import { Notice } from '../../ui/molecules/Notice';
import { DataTable, type Column } from '../../ui/organisms/DataTable';
import { closeProcess, fetchProcesses, openProcess, type VotingProcessSummary } from './votingApi';
import { VotingProcessForm } from './VotingProcessForm';
import styles from './VotingPage.module.css';

type View = { name: 'list' } | { name: 'edit'; processId: string | null };
type Pending = { kind: 'open' | 'close'; process: VotingProcessSummary } | null;

const day = (iso: string) => iso.slice(0, 10);

export function VotingPage({ accessToken }: { accessToken: string }) {
  const { t, code } = useI18n();
  const [view, setView] = useState<View>({ name: 'list' });
  const [processes, setProcesses] = useState<VotingProcessSummary[] | null>(null);
  const [failed, setFailed] = useState(false);
  const [pending, setPending] = useState<Pending>(null);
  const [actionFailed, setActionFailed] = useState(false);

  const load = useCallback(() => {
    setFailed(false);
    return fetchProcesses(accessToken).then(setProcesses).catch(() => setFailed(true));
  }, [accessToken]);

  useEffect(() => {
    void load();
  }, [load]);

  if (view.name === 'edit') {
    return (
      <VotingProcessForm
        accessToken={accessToken}
        processId={view.processId}
        onBack={() => setView({ name: 'list' })}
        onChanged={() => void load()}
      />
    );
  }

  const confirm = async () => {
    if (!pending) return;
    const { kind, process } = pending;
    setPending(null);
    setActionFailed(false);
    try {
      await (kind === 'open' ? openProcess : closeProcess)(accessToken, process.processId, process.rowVersion);
      await load();
    } catch {
      setActionFailed(true);
    }
  };

  const columns: Column<VotingProcessSummary>[] = [
    { header: t('voting_col_title'), render: (row) => row.title },
    { header: t('voting_col_status'), render: (row) => <Chip tone={row.status === 'OPEN' ? 'success' : 'neutral'}>{code('voting_status', row.status)}</Chip> },
    { header: t('voting_col_opens'), render: (row) => day(row.opensAt) },
    { header: t('voting_col_closes'), render: (row) => day(row.closesAt) },
    {
      header: t('voting_col_actions'),
      render: (row) => (
        <span className={styles.actions}>
          <Button variant="secondary" onClick={() => setView({ name: 'edit', processId: row.processId })}>
            {row.status === 'DRAFT' ? t('voting_edit') : t('voting_view')}
          </Button>
          {row.status === 'DRAFT' && <Button variant="primary" onClick={() => setPending({ kind: 'open', process: row })}>{t('voting_open')}</Button>}
          {row.status === 'OPEN' && <Button variant="ghost" onClick={() => setPending({ kind: 'close', process: row })}>{t('voting_close')}</Button>}
        </span>
      ),
    },
  ];

  return (
    <div className={styles.stack}>
      <Card
        title={processes ? t('voting_count', { count: processes.length }) : t('nav_voting')}
        actions={<Button icon="plus" onClick={() => setView({ name: 'edit', processId: null })}>{t('voting_new')}</Button>}
      >
        <p>{t('voting_intro')}</p>
        {actionFailed && <Notice tone="danger" alert>{t('voting_action_error')}</Notice>}
        {failed && <Notice tone="danger" alert>{t('voting_error')}</Notice>}
        {!processes && !failed && <Spinner />}
        {processes && processes.length === 0 && <Notice>{t('voting_empty')}</Notice>}
        {processes && processes.length > 0 && <DataTable columns={columns} rows={processes} rowKey={(row) => row.processId} />}
      </Card>
      {pending && (
        <ConfirmDialog
          destructive={pending.kind === 'close'}
          title={t(pending.kind === 'open' ? 'voting_open_title' : 'voting_close_title')}
          message={t(pending.kind === 'open' ? 'voting_open_message' : 'voting_close_message')}
          confirmLabel={t(pending.kind === 'open' ? 'voting_open_confirm' : 'voting_close_confirm')}
          cancelLabel={t('voting_cancel')}
          onConfirm={() => void confirm()}
          onCancel={() => setPending(null)}
        />
      )}
    </div>
  );
}
