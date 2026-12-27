import { useEffect, useRef, useState, type FormEvent } from 'react';
import { useI18n } from '../../i18n/I18nContext';
import type { TranslationKey } from '../../i18n';
import { Button } from '../../ui/atoms/Button';
import { Spinner } from '../../ui/atoms/Spinner';
import { Card } from '../../ui/molecules/Card';
import { Notice } from '../../ui/molecules/Notice';
import { DataTable, type Column } from '../../ui/organisms/DataTable';
import { fetchWorks, registerPaymentVoucher, type PublishedWork } from './worksApi';

type Outcome = { tone: 'success' | 'danger'; key: TranslationKey } | null;

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
/** Positive USD amount with at most two decimals; works-svc applies the same rule. */
const AMOUNT = /^(?!0+(\.0{1,2})?$)\d+(\.\d{1,2})?$/;

export function WorksPage({ accessToken }: { accessToken: string }) {
  const { t } = useI18n();
  const [works, setWorks] = useState<PublishedWork[] | null>(null);
  const [failed, setFailed] = useState(false);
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
    fetchWorks(accessToken)
      .then((result) => active && setWorks(result))
      .catch(() => active && setFailed(true));
    return () => {
      active = false;
    };
  }, [accessToken]);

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
    { header: t('works_published'), render: (row) => row.publishedAt },
  ];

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
      <Card title={works ? t('works_count', { count: works.length }) : undefined}>
        {failed && <Notice tone="danger" alert>{t('works_error')}</Notice>}
        {!works && !failed && <Spinner />}
        {works && works.length === 0 && <Notice>{t('works_empty')}</Notice>}
        {works && works.length > 0 && <DataTable columns={columns} rows={works} rowKey={(row) => row.workId} />}
      </Card>
    </>
  );
}
