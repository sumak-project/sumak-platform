package ec.gob.sumak.works.application;

import ec.gob.sumak.works.domain.VoucherState;
import java.util.UUID;

public record VoucherResult(
    UUID certificateRef, UUID requestRef, VoucherState state, long version) {}
