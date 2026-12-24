package com.bondplatform.dataprocessing.pipeline.adapter.config;

import com.bondplatform.dataprocessing.canonical.application.CanonicalFileStore;
import com.bondplatform.dataprocessing.canonical.application.JsonDocumentReader;
import com.bondplatform.dataprocessing.canonical.application.JsonRejectionStore;
import com.bondplatform.dataprocessing.canonical.application.RejectedRecordStore;
import com.bondplatform.dataprocessing.contract.application.ContractRegistry;
import com.bondplatform.dataprocessing.contract.domain.DatasetUrn;
import com.bondplatform.dataprocessing.contract.domain.RuleRegistry;
import com.bondplatform.dataprocessing.job.application.JobCompletion;
import com.bondplatform.dataprocessing.pipeline.application.BhavcopyHandler;
import com.bondplatform.dataprocessing.pipeline.application.NsdlHandler;
import com.bondplatform.dataprocessing.pipeline.application.ReportedTradesHandler;
import com.bondplatform.dataprocessing.publication.application.PublishDailyMarketSummaries;
import com.bondplatform.dataprocessing.publication.application.PublishReportedTrades;
import com.bondplatform.dataprocessing.publication.application.PublishSecurityDetails;
import com.bondplatform.dataprocessing.publication.application.YieldMetrics;
import com.bondplatform.dataprocessing.shared.domain.DatasetUrns;
import com.bondplatform.dataprocessing.source.application.LoadManifest;
import com.bondplatform.dataprocessing.source.application.SourceObjectReader;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.support.TransactionOperations;

/** Creates a handler for each dataset the worker processes. */
@Configuration(proxyBeanMethods = false)
public class PipelineConfiguration {

  /** The BSE debt bhavcopy dataset. */
  static final DatasetUrn BSE_DEBT_TRADES = new DatasetUrn(DatasetUrns.BSE_DEBT_TRADES);

  /** The BSE reported-trades dataset. */
  static final DatasetUrn BSE_ICDM_TRADES = new DatasetUrn(DatasetUrns.BSE_ICDM_TRADES);

  /** The NSDL security-details dataset. */
  static final DatasetUrn NSDL_SECURITY = new DatasetUrn(DatasetUrns.NSDL_SECURITY);

  /** Processes NSDL security-details jobs with the deployed NSDL contracts. */
  @Bean
  public NsdlHandler nsdlHandler(
      ContractRegistry contracts,
      RuleRegistry rules,
      LoadManifest manifests,
      SourceObjectReader sources,
      JsonDocumentReader documents,
      CanonicalFileStore canonicalFiles,
      JsonRejectionStore rejections,
      JobCompletion completion,
      PublishSecurityDetails publication,
      YieldMetrics yieldMetrics,
      TransactionOperations transactions) {
    return new NsdlHandler(
        contracts.contractsFor(NSDL_SECURITY),
        rules,
        manifests,
        sources,
        documents,
        canonicalFiles,
        rejections,
        completion,
        publication,
        yieldMetrics,
        transactions);
  }

  /** Processes BSE debt bhavcopy jobs with the deployed bhavcopy contracts. */
  @Bean
  public BhavcopyHandler bhavcopyHandler(
      ContractRegistry contracts,
      RuleRegistry rules,
      LoadManifest manifests,
      SourceObjectReader sources,
      CanonicalFileStore canonicalFiles,
      RejectedRecordStore rejectedRecords,
      JobCompletion completion,
      PublishDailyMarketSummaries publication,
      YieldMetrics yieldMetrics,
      TransactionOperations transactions) {
    return new BhavcopyHandler(
        contracts.contractsFor(BSE_DEBT_TRADES),
        rules,
        manifests,
        sources,
        canonicalFiles,
        rejectedRecords,
        completion,
        publication,
        yieldMetrics,
        transactions);
  }

  /** Processes BSE reported-trades jobs with the deployed reported-trades contracts. */
  @Bean
  public ReportedTradesHandler reportedTradesHandler(
      ContractRegistry contracts,
      RuleRegistry rules,
      LoadManifest manifests,
      SourceObjectReader sources,
      CanonicalFileStore canonicalFiles,
      RejectedRecordStore rejectedRecords,
      JobCompletion completion,
      PublishReportedTrades publication,
      YieldMetrics yieldMetrics,
      TransactionOperations transactions) {
    return new ReportedTradesHandler(
        contracts.contractsFor(BSE_ICDM_TRADES),
        rules,
        manifests,
        sources,
        canonicalFiles,
        rejectedRecords,
        completion,
        publication,
        yieldMetrics,
        transactions);
  }
}
