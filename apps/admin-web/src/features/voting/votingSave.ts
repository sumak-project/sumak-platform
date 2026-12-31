import {
  addOption, createProcess, updateOption, updateProcess,
} from './votingApi';
import {
  closesInstant, opensInstant, optionContent, optionInput, processContent, projectInputs, type ProcessForm,
} from './votingForm';

export interface Saved { processId: string; rowVersion: number }

/**
 * Saves a DRAFT: one create for a new process, otherwise the process fields and then every program in screen order.
 * Each call returns the next row version, which the following call must present (optimistic concurrency).
 */
export async function saveDraft(accessToken: string, form: ProcessForm): Promise<Saved> {
  const common = {
    title: form.title.es.trim(),
    opensAt: opensInstant(form.opensAt),
    closesAt: closesInstant(form.closesAt),
    content: processContent(form),
  };
  if (form.processId === null) {
    const created = await createProcess(accessToken, {
      ...common,
      ruleRef: form.ruleRef.trim(),
      protocolVersion: form.protocolVersion.trim(),
      options: form.programs.map((program, index) => optionInput(program, index)),
    });
    return { processId: created.processId, rowVersion: created.rowVersion };
  }
  const processId = form.processId;
  let version = (await updateProcess(accessToken, { processId, expectedVersion: form.rowVersion, ...common })).rowVersion;
  for (const [position, program] of form.programs.entries()) {
    const command = program.optionId
      ? await updateOption(accessToken, {
          processId,
          optionId: program.optionId,
          expectedVersion: version,
          parishRef: program.parishRef,
          displayLabel: program.label.es.trim(),
          enabled: program.enabled,
          position,
          content: optionContent(program),
          projects: projectInputs(program),
        })
      : await addOption(accessToken, { processId, expectedVersion: version, option: optionInput(program, position) });
    version = command.rowVersion;
  }
  return { processId, rowVersion: version };
}
