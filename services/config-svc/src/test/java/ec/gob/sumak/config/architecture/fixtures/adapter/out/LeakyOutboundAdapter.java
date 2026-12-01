package ec.gob.sumak.config.architecture.fixtures.adapter.out;

import ec.gob.sumak.config.domain.ConfigurationRuleStatus;

/** Violating fixture: depends on a type outside the root the rule is applied to. */
public final class LeakyOutboundAdapter {
  ConfigurationRuleStatus foreignModule;
}
