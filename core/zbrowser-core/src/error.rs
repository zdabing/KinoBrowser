use thiserror::Error;

#[derive(Debug, Error, uniffi::Error)]
pub enum CoreError {
    #[error("Invalid URL: {detail}")]
    InvalidUrl { detail: String },
    #[error("Parse error: {detail}")]
    ParseError { detail: String },
    #[error("Crypto error: {detail}")]
    CryptoError { detail: String },
    #[error("Network error: {detail}")]
    NetworkError { detail: String },
    #[error("IO error: {detail}")]
    IoError { detail: String },
    #[error("Token expired: {detail}")]
    TokenExpired { detail: String },
    #[error("Relay limit exceeded: {detail}")]
    RelayLimitExceeded { detail: String },
    #[error("Task not found: {detail}")]
    TaskNotFound { detail: String },
    #[error("Cancelled: {detail}")]
    Cancelled { detail: String },
}

impl From<std::io::Error> for CoreError {
    fn from(err: std::io::Error) -> Self {
        CoreError::IoError {
            detail: err.to_string(),
        }
    }
}

impl From<url::ParseError> for CoreError {
    fn from(err: url::ParseError) -> Self {
        CoreError::InvalidUrl {
            detail: err.to_string(),
        }
    }
}

impl From<reqwest::Error> for CoreError {
    fn from(err: reqwest::Error) -> Self {
        CoreError::NetworkError {
            detail: err.to_string(),
        }
    }
}
