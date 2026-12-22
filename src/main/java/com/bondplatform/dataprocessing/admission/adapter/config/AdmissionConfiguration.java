package com.bondplatform.dataprocessing.admission.adapter.config;

import com.bondplatform.dataprocessing.admission.application.ReadmitStoredJobs;
import com.bondplatform.dataprocessing.admission.domain.SubmissionValidator;
import com.bondplatform.dataprocessing.contract.application.ContractRegistry;
import com.bondplatform.dataprocessing.job.application.IngestionRequestRepository;
import com.bondplatform.dataprocessing.outbox.application.OutboxEventStore;
import com.bondplatform.dataprocessing.shared.supplier.IdSupplier;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Wires the submission validator and the readmission of stored jobs. */
@Configuration(proxyBeanMethods = false)
public class AdmissionConfiguration {

  /**
   * Returns a validator accepting exactly the datasets with configured contracts; a dataset without
   * admission rules stops the application.
   */
  @Bean
  public SubmissionValidator submissionValidator(ContractRegistry contracts) {
    return new SubmissionValidator(contracts.datasets());
  }

  /**
   * Returns the readmission of stored jobs, one read-committed transaction per ordering group (LLD
   * section 25.2); no entry point calls it yet.
   */
  @Bean
  public ReadmitStoredJobs readmitStoredJobs(
      ContractRegistry contracts,
      IngestionRequestRepository requests,
      OutboxEventStore outbox,
      PlatformTransactionManager transactionManager,
      Clock clock,
      IdSupplier idSupplier) {
    TransactionTemplate transactions = new TransactionTemplate(transactionManager);
    transactions.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    return new ReadmitStoredJobs(contracts, requests, outbox, transactions, clock, idSupplier);
  }
}
