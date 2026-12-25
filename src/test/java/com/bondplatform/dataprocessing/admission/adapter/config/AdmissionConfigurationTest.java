package com.bondplatform.dataprocessing.admission.adapter.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bondplatform.dataprocessing.admission.SubmissionEvents;
import com.bondplatform.dataprocessing.admission.application.ReadmitStoredJobs;
import com.bondplatform.dataprocessing.admission.domain.ReadmissionOutcome;
import com.bondplatform.dataprocessing.admission.domain.ReprocessDataset;
import com.bondplatform.dataprocessing.admission.domain.ReprocessLabel;
import com.bondplatform.dataprocessing.admission.domain.SubmissionResult;
import com.bondplatform.dataprocessing.admission.domain.SubmissionValidator;
import com.bondplatform.dataprocessing.contract.adapter.config.ClasspathContractCatalog;
import com.bondplatform.dataprocessing.contract.adapter.config.ContractProperties.ContractPair;
import com.bondplatform.dataprocessing.contract.adapter.yaml.YamlContractLoader;
import com.bondplatform.dataprocessing.contract.application.ContractRegistry;
import com.bondplatform.dataprocessing.contract.domain.ContractValidator;
import com.bondplatform.dataprocessing.contract.domain.RuleRegistry;
import com.bondplatform.dataprocessing.job.application.IngestionRequestRepository;
import com.bondplatform.dataprocessing.job.domain.OrderingGroup;
import com.bondplatform.dataprocessing.outbox.application.OutboxDeliveryStore;
import com.bondplatform.dataprocessing.outbox.application.OutboxDispatcher;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;

class AdmissionConfigurationTest {

  private static final ContractRegistry CONTRACTS =
      new ClasspathContractCatalog(
              new YamlContractLoader(), new ContractValidator(RuleRegistry.standard()))
          .load(List.of(new ContractPair("nsdl-security-json-v6", "nsdl-security-mapping-v6")));

  @Test
  void validatorAcceptsOnlyDatasetsThatHaveContracts() {
    SubmissionValidator validator = new AdmissionConfiguration().submissionValidator(CONTRACTS);

    assertThat(validator.validate(SubmissionEvents.nsdl("run_202", "INE121A07QY9"), "run_202"))
        .isInstanceOf(SubmissionResult.Valid.class);
    assertThat(validator.validate(SubmissionEvents.bse("run_101", "2026-09-21"), "run_101"))
        .isInstanceOf(SubmissionResult.Invalid.class);
  }

  // U-ADM-06: each group is one read-committed transaction, so reads after the lock see every job
  // committed before it
  @Test
  void readmissionRunsEachGroupInOneReadCommittedTransaction() {
    PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    TransactionStatus status = mock(TransactionStatus.class);
    when(manager.getTransaction(any())).thenReturn(status);
    IngestionRequestRepository requests = mock(IngestionRequestRepository.class);
    when(requests.findLatestCompleted(any(), any())).thenReturn(Optional.empty());
    ReadmitStoredJobs readmit =
        new AdmissionConfiguration()
            .readmitStoredJobs(
                CONTRACTS,
                requests,
                event -> {},
                mock(OutboxDeliveryStore.class),
                mock(OutboxDispatcher.class),
                manager,
                Clock.systemUTC(),
                (metric, value, dimensions) -> {},
                UUID::randomUUID);

    ReadmissionOutcome outcome =
        readmit.readmitGroup(
            ReprocessDataset.NSDL, new ReprocessLabel("a"), new OrderingGroup("isin:A"));

    assertThat(outcome).isEqualTo(ReadmissionOutcome.SKIPPED);
    ArgumentCaptor<TransactionDefinition> definition =
        ArgumentCaptor.forClass(TransactionDefinition.class);
    verify(manager).getTransaction(definition.capture());
    assertThat(definition.getValue().getIsolationLevel())
        .isEqualTo(TransactionDefinition.ISOLATION_READ_COMMITTED);
    verify(manager).commit(status);
    verify(requests).lockOrderingGroup(new OrderingGroup("isin:A"));
  }
}
