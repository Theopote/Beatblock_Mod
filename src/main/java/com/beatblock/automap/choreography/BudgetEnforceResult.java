package com.beatblock.automap.choreography;

import com.beatblock.automap.choreography.grammar.ChoreographyPhraseInstance;

import java.util.List;

/** Accepted instances plus rejection traces from {@link ChoreographyBudgetEnforcer}. */
public record BudgetEnforceResult(
	List<ChoreographyPhraseInstance> accepted,
	List<PhraseCompileTrace> traces
) {
	public BudgetEnforceResult {
		accepted = accepted != null ? List.copyOf(accepted) : List.of();
		traces = traces != null ? List.copyOf(traces) : List.of();
	}

	public static BudgetEnforceResult empty() {
		return new BudgetEnforceResult(List.of(), List.of());
	}
}
