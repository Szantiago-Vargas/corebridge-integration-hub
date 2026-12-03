package com.corebridge.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/** Repositorio Spring Data JPA de {@link MftBatchTransfer}. */
@Repository
public interface MftBatchTransferRepository extends JpaRepository<MftBatchTransfer, UUID> {

    Optional<MftBatchTransfer> findByBatchId(String batchId);

    List<MftBatchTransfer> findByStatus(MftBatchTransferStatus status);
}
