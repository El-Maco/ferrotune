//! Optional Lidarr integration.
//!
//! Everything in this module is on-demand and opt-in. Nothing starts at server
//! boot and no request is made unless an admin has enabled and configured the
//! integration. Failures are reported to the caller and never affect core
//! library, search, or playback behaviour.

pub mod client;
pub mod config;
pub mod matching;
pub mod types;

pub use client::{cache, LidarrClient, LidarrError};
pub use config::LidarrConfig;
