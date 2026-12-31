import { useEffect, useRef, useState, type FormEvent } from 'react';
import { useI18n } from '../../i18n/I18nContext';
import type { TranslationKey } from '../../i18n';
import { Button } from '../../ui/atoms/Button';
import { Spinner } from '../../ui/atoms/Spinner';
import { Card } from '../../ui/molecules/Card';
import { Notice } from '../../ui/molecules/Notice';
import { DataTable, type Column } from '../../ui/organisms/DataTable';
import { ProgressEditor } from './ProgressEditor';
import { WorkEditor } from './WorkEditor';
import { fetchWorks, registerPaymentVoucher, type PublishedWork } from './worksApi';

type View = { kind: 'list' } | { kind: 'create' } | { kind: 'edit'; work: PublishedWork } | { kind: 'progress'; work: PublishedWork };

type Outcome = { tone: 'success' | 'danger'; key: TranslationKey } | null;

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
/** Positive USD amount with at most two decimals; works-svc applies the same rule. */
const AMOUNT = /^(?!0+(\.0{1,2})?$)\d+(\.\d{1,2})?$/;

export function WorksPage({ accessToken }: { accessToken: string }) {
  const { t, code } = useI18n();
  const [works, setWorks] = useState<PublishedWork[] | null>(null);
  const [failed, setFailed] = useState(false);
  const [view, setView] = useState<View>({ kind: 'list' });
  // Bumped after a write so the list is fetched again when the user returns to it.
  const [reloads, setReloads] = useState(0);
  const [certificateRef, setCertificateRef] = useState('');
  const [workId, setWorkId] = useState('');
  const [lineRef, setLineRef] = useState('');
  const [amount, setAmount] = useState('');
  const [busy, setBusy] = useState(false);
  const [outcome, setOutcome] = useState<Outcome>(null);
  // Kept across a failed submission so a retry of the same claim is deduplicated by works-svc.
  const requestRef = useRef<string | null>(null);

  useEffect(() => {
    let active = true;
    setFailed(false);
    fetchWorks(accessToken)
      .then((result) => active && setWorks(result))
      .catch(() => active && setFailed(true));
    return () => {
      active = false;
    };
  }, [accessToken, reloads]);

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    const claimedAmount = amount.trim();
    if (![certificateRef, workId, lineRef].every((value) => UUID.test(value.trim())) || !AMOUNT.test(claimedAmount)) {
      setOutcome({ tone: 'danger', key: 'works_voucher_invalid' });
      return;
    }
    requestRef.current ??= crypto.randomUUID();
    setBusy(true);
    setOutcome(null);
    try {
      await registerPaymentVoucher(accessToken, {
        certificateRef: certificateRef.trim(),
        workId: workId.trim(),
        lineRef: lineRef.trim(),
        requestRef: requestRef.current,
        claimedAmount,
      });
      requestRef.current = null;
      setOutcome({ tone: 'success', key: 'works_voucher_ok' });
      setCertificateRef('');
      setWorkId('');
      setLineRef('');
      setAmount('');
    } catch {
      setOutcome({ tone: 'danger', key: 'works_voucher_error' });
    } finally {
      setBusy(false);
    }
  };

  const columns: Column<PublishedWork>[] = [
    { header: t('works_title'), render: (row) => row.title },
    { header: t('works_parish'), code: true, render: (row) => row.parishRef },
    { header: t('works_version'), render: (row) => String(row.publicationVersion) },
    { header: t('works_status'), render: (row) => code('workstatus', row.status) },
    { header: t('works_physical'), render: (row) => `${row.physicalProgress}%` },
    { header: t('works_financial'), render: (row) => `${row.financialProgress}%` },
    {
      header: t('works_published'),
      render: (row) => row.publishedAt,
    },
    {
      header: t('works_actions'),
      render: (row) => (
        <>
          <Button variant="ghost" onClick={() => setView({ kind: 'edit', work: row })}>{t('works_edit')}</Button>
          <Button variant="ghost" onClick={() => setView({ kind: 'progress', work: row })}>{t('works_progress')}</Button>
        </>
      ),
    },
  ];

  const backToList = () => {
    setView({ kind: 'list' });
    setReloads((n) => n + 1);
  };

  if (view.kind !== 'list') {
    const title = view.kind === 'create' ? 'works_new_title' : view.kind === 'edit' ? 'works_edit_title' : 'works_progress_title';
    return (
      <Card title={t(title)} actions={<Button variant="secondary" onClick={backToList}>{t('works_back')}</Button>}>
        {view.kind === 'create' && <WorkEditor accessToken={accessToken} work={null} onPublished={() => setReloads((n) => n + 1)} />}
        {view.kind === 'edit' && <WorkEditor key={view.work.workId} accessToken={accessToken} work={view.work} onPublished={() => setReloads((n) => n + 1)} />}
        {view.kind === 'progress' && <ProgressEditor key={view.work.workId} accessToken={accessToken} work={view.work} onSaved={() => setReloads((n) => n + 1)} />}
      </Card>
    );
  }

  return (
    <>
      <Card title={t('works_voucher_title')}>
        <form noValidate onSubmit={(event) => void submit(event)}>
          <label htmlFor="voucher-certificate">{t('works_certificate')}</label>
          <input id="voucher-certificate" value={certificateRef} onChange={(event) => setCertificateRef(event.target.value)} />
          <label htmlFor="voucher-work">{t('works_work')}</label>
          <input id="voucher-work" value={workId} onChange={(event) => setWorkId(event.target.value)} />
          <label htmlFor="voucher-line">{t('works_line')}</label>
          <input id="voucher-line" value={lineRef} onChange={(event) => setLineRef(event.target.value)} />
          <label htmlFor="voucher-amount">{t('works_amount')}</label>
          <input id="voucher-amount" inputMode="decimal" value={amount} onChange={(event) => setAmount(event.target.value)} />
          <Button type="submit" disabled={busy}>{t('works_voucher_submit')}</Button>
        </form>
        {outcome && <Notice tone={outcome.tone} alert={outcome.tone === 'danger'}>{t(outcome.key)}</Notice>}
      </Card>
      <Card title={works ? t('works_count', { count: works.length }) : undefined} actions={<Button onClick={() => setView({ kind: 'create' })}>{t('works_new')}</Button>}>
        {failed && <Notice tone="danger" alert>{t('works_error')}</Notice>}
        {!works && !failed && <Spinner />}
        {works && works.length === 0 && <Notice>{t('works_empty')}</Notice>}
        {works && works.length > 0 && <DataTable columns={columns} rows={works} rowKey={(row) => row.workId} />}
      </Card>
    </>
  );
}
