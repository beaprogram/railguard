# Oracle schema

Payment intake applies these Flyway migrations. Start the entire local stack to let the services share the same schema, or use the local release setup to create one Oracle schema per namespace. All fixtures are fictional.

| Migration | Contents |
| --- | --- |
| V1 | Customer limits, usage, replay-key registry, monthly range partitions for payments and exceptions, and audit history |
| V2 | `LIMITS_PKG` with serialized reservations, named errors and transaction-aware release |
| V3 | Archive control, durable staging and `ARCHIVE_PKG.ARCHIVE_OLDER_THAN` with ROW and BULK engines |
| V4 | Local composite index for the exception queue |
| V5 | Spring Batch metadata, created in the same migration sequence as the ledger |

The archive package's row loop performs one staging insert at a time. `BULK COLLECT` and `FORALL` fetch and write groups of records, like carrying a tray of folders instead of making a trip for each folder. The separate partition-exchange benchmark only swaps a closed, synthetic date partition. The live job retains source rows until validation because the partition DDL commits immediately.

The V5 metadata definitions are adapted from Spring Batch Core 5.2.6. [Apache License 2.0](licenses/Apache-2.0.txt).
