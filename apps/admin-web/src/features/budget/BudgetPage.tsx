import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { useI18n } from '../../i18n/I18nContext';
import type { TranslationKey } from '../../i18n';
import { Button } from '../../ui/atoms/Button';
import { Spinner } from '../../ui/atoms/Spinner';
import { Card } from '../../ui/molecules/Card';
import { Notice } from '../../ui/molecules/Notice';
import { DataTable, type Column } from '../../ui/organisms/DataTable';
import { createFiscalYear, fetchPublishedBudgets, type PublishedBudget } from './budgetApi';

type Outcome = { tone: 'success' | 'danger'; key: TranslationKey } | null;

export function BudgetPage({ accessToken }: { accessToken: string }) {
  const { t } = useI18n();
  const [budgets, setBudgets] = useState<PublishedBudget[] | null>(null);
  const [failed, setFailed] = useState(false);
  const [year, setYear] = useState('');
  const [busy, setBusy] = useState(false);
  const [outcome, setOutcome] = useState<Outcome>(null);

  const load = useCallback(() => {
    setBudgets(null);
    setFailed(false);
    return fetchPublishedBudgets(accessToken)
      .then(setBudgets)
      .catch(() => setFailed(true));
  }, [accessToken]);

  useEffect(() => {
    let active = true;
    fetchPublishedBudgets(accessToken)
      .then((result) => active && setBudgets(result))
      .catch(() => active && setFailed(true));
    return () => {
      active = false;
    };
  }, [accessToken]);

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    const value = Number(year);
    if (!Number.isInteger(value) || value < 2000 || value > 2100) {
      setOutcome({ tone: 'danger', key: 'budget_create_invalid' });
      return;
    }
    setBusy(true);
    setOutcome(null);
    try {
      await createFiscalYear(accessToken, value);
      setOutcome({ tone: 'success', key: 'budget_create_ok' });
      setYear('');
      await load();
    } catch {
      setOutcome({ tone: 'danger', key: 'budget_create_error' });
    } finally {
      setBusy(false);
    }
  };

  const columns: Column<PublishedBudget>[] = [
    { header: t('budget_year'), render: (row) => String(row.year) },
    { header: t('budget_version'), render: (row) => String(row.publicationVersion) },
    { header: t('budget_codified'), code: true, render: (row) => row.totalCodified },
    { header: t('budget_committed'), code: true, render: (row) => row.totalCommitted },
    { header: t('budget_accrued'), code: true, render: (row) => row.totalAccrued },
    { header: t('budget_lines'), render: (row) => String(row.lineCount) },
  ];

  return (
    <>
      <Card title={t('budget_create_title')}>
        <form noValidate onSubmit={(event) => void submit(event)}>
          <label htmlFor="budget-year">{t('budget_year')}</label>
          <input
            id="budget-year"
            type="number"
            inputMode="numeric"
            min={2000}
            max={2100}
            value={year}
            onChange={(event) => setYear(event.target.value)}
          />
          <Button type="submit" disabled={busy}>{t('budget_create_submit')}</Button>
        </form>
        {outcome && <Notice tone={outcome.tone} alert={outcome.tone === 'danger'}>{t(outcome.key)}</Notice>}
      </Card>
      <Card title={budgets ? t('budget_count', { count: budgets.length }) : undefined}>
        {failed && <Notice tone="danger" alert>{t('budget_error')}</Notice>}
        {!budgets && !failed && <Spinner />}
        {budgets && budgets.length === 0 && <Notice>{t('budget_empty')}</Notice>}
        {budgets && budgets.length > 0 && (
          <DataTable columns={columns} rows={budgets} rowKey={(row) => row.budgetVersionRef} />
        )}
      </Card>
    </>
  );
}
