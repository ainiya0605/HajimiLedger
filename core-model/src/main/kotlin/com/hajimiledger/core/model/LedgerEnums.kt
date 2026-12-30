package com.hajimiledger.core.model

enum class TransactionType {
    EXPENSE,
    INCOME,
    REFUND,
    TRANSFER
}

enum class AccountType {
    WECHAT,
    ALIPAY,
    DEBIT_CARD,
    CREDIT_CARD,
    LIABILITY,
    CASH,
    OTHER;

    val isLiability: Boolean
        get() = this == CREDIT_CARD || this == LIABILITY
}

enum class CategoryKind {
    EXPENSE,
    INCOME,
    REFUND
}

enum class SourceType {
    MANUAL,
    NOTIFICATION,
    ACCESSIBILITY,
    MERGED
}

enum class CaptureChannel {
    NOTIFICATION,
    ACCESSIBILITY
}

enum class SourceChannel {
    WECHAT_PAY,
    ALIPAY,
    UNIONPAY,
    BANK_SMS,
    BANK_APP,
    MEITUAN,
    JD,
    PDD,
    DOUYIN,
    TAOBAO,
    ECOMMERCE,
    FOREIGN_CARD,
    MANUAL
}

enum class RateSource {
    EXACT_SAME_CURRENCY,
    NO_CONVERSION,
    ESTIMATED_LOCAL_RATE,
    BANK_CONFIRMED,
    USER_CONFIRMED
}

enum class ReviewState {
    CONFIRMED,
    NEEDS_REVIEW
}

enum class ReviewReason {
    POSSIBLE_DUPLICATE,
    AMBIGUOUS_MERGE_CANDIDATE,
    CROSS_CURRENCY_ACCOUNT_ESTIMATED,
    TRANSFER_TARGET_AMOUNT_REQUIRED,
    MERGED_INTO_CANDIDATE
}

enum class CaptureStatus {
    BOOKED,
    BOOKED_NEEDS_REVIEW,
    MERGED,
    PENDING_USER_INPUT,
    IGNORED_FILTER,
    IGNORED_DUP,
    IGNORED_DELETED_TRADE,
    IGNORED_BY_USER,
    PARSE_FAILED
}
