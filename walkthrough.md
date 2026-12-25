# Security Summary

**Reviewed Files**: 26
**Issues Resolved**: 4

### Issues Resolved
| Area | File | Line | What Was Happening | Impact | Status | How It Was Fixed |
|---|---|---|---|---|---|---|
| Endpoint & Host Validation | `app/src/main/java/com/example/data/network/LiveSpotTradingClient.kt` | 104 | `TradeOnlySecurityGuard.assertEndpointAllowed` inspected URL substrings without parsing the full URL host or enforcing HTTPS scheme. | High | Fixed | Parsed URLs with OkHttp's `toHttpUrl()`, enforced strict `isHttps`, and restricted hosts to an explicit allowlist of official Binance, HTX, and Indodax endpoints plus exact Spot paths. |
| Cloud Backup Exposure | `app/src/main/res/xml/backup_rules.xml` & `data_extraction_rules.xml` | 8 | Empty `<full-backup-content>` and `<data-extraction-rules>` rules did not exclude encrypted API credential preferences and bot configuration DataStore files from Android backup/device transfer. | Medium | Fixed | Explicitly excluded `quantpulse_secure_api_prefs.xml` (`sharedpref`) and `quantpulse_live_prefs.preferences_pb` (`datastore`) from cloud backup and device transfer. |
| Custom Server URL Validation | `app/src/main/java/com/example/ui/QuantPulseViewModel.kt` | 388 | Optional `customVpsUrl` in Settings accepted arbitrary text or unencrypted `http://` schemes. | Medium | Fixed | Validated non-empty URLs via `toHttpUrlOrNull()` requiring a valid `https://` scheme before saving settings. |
| Mid-Flight Key Revocation & Bot Halt | `app/src/main/java/com/example/ui/QuantPulseViewModel.kt` | 747 | Live Spot order failures throwing `SecurityException` surfaced a snackbar without immediately wiping credentials and stopping the live bot outside the initial verification screen. | High | Fixed | Added `handleSecurityViolation` across all live buy, sell, and automated execution paths to wipe stored API keys, disable the active Live Bot immediately, and flag the exchange status. |

### Safeguards Verified
| Area | File | How It's Protected |
|---|---|---|
| Encrypted API Key Storage | `app/src/main/java/com/example/data/local/SecureApiCredentialStore.kt` | Uses Android Keystore AES-256-GCM to encrypt exchange API keys and secrets in private app preferences (`MODE_PRIVATE`). |
| Trade-Only API Restriction Guard | `app/src/main/java/com/example/data/network/LiveSpotTradingClient.kt` | Verifies exchange permission flags before orders, permanently blocks any withdrawal, deposit, or transfer path/method, and ensures Live Bot only triggers Spot Buy/Sell orders. |
| Concurrency & State Isolation | `app/src/main/java/com/example/ui/QuantPulseViewModel.kt` | Synchronizes bot configuration toggles, paper trades, and live Spot order commits with dedicated coroutine mutexes while keeping Paper Simulation and Live Spot state/logs separate. |

## PoC Verification

### Unapproved Host or Insecure Endpoint Check in Trade-Only Guard

#### Summary
| Field | Value |
|---|---|
| Issue Type | Improper Endpoint & Host Validation |
| Impact | High |
| Affected File | `app/src/main/java/com/example/data/network/LiveSpotTradingClient.kt:104` |
| Test Scenario | `TradeOnlySecurityGuard.assertEndpointAllowed("https://api.binance.com.attacker.test/api/v3/order", AllowedTradeOnlyAction.PLACE_SPOT_BUY_ORDER)` |

#### How It Was Fixed
`assertEndpointAllowed` now parses the candidate URL with OkHttp `toHttpUrl()`, rejects non-HTTPS requests, verifies the parsed host matches an exact allowlist of official exchange domains, and checks that the encoded path matches an approved Spot Trade-Only path.

#### Step-by-Step Trace
| Step | What Happens in the Code | Outcome |
|---|---|---|
| 1 | Test URL enters `TradeOnlySecurityGuard.assertEndpointAllowed(...)` | URL parsed via `url.toHttpUrl()` |
| 2 | `httpUrl.host` resolves to `"api.binance.com.attacker.test"` at `LiveSpotTradingClient.kt:114` | Host check against `ALLOWED_EXCHANGE_HOSTS` fails |
| 3 | Throws `SecurityException` blocking any network request | **Handled Safely** |

#### Conclusion
**Fix Verified** - Lookalike subdomains, unencrypted HTTP URLs, and non-Spot endpoints are rejected before any signed request or credential header can be transmitted.

### Android Auto-Backup Exclusion for Credential Storage

#### Summary
| Field | Value |
|---|---|
| Issue Type | Sensitive Data Included in Cloud Backup |
| Impact | Medium |
| Affected File | `app/src/main/res/xml/backup_rules.xml:8` |
| Test Scenario | Android Auto-Backup / Device-to-Device transfer inspecting `quantpulse_secure_api_prefs.xml` |

#### How It Was Fixed
Added explicit `<exclude>` entries for `quantpulse_secure_api_prefs.xml` and `quantpulse_live_prefs.preferences_pb` in both `backup_rules.xml` and `data_extraction_rules.xml`.

#### Step-by-Step Trace
| Step | What Happens in the Code | Outcome |
|---|---|---|
| 1 | Backup manager reads `android:fullBackupContent` and `android:dataExtractionRules` from `AndroidManifest.xml` | Loads XML rule files |
| 2 | Evaluates `<exclude domain="sharedpref" path="quantpulse_secure_api_prefs.xml" />` | Credential store excluded from cloud & transfer snapshots |
| 3 | Sensitive app preferences stay strictly local to the device hardware Keystore | **Handled Safely** |

#### Conclusion
**Fix Verified** - Encrypted exchange credentials and trading state preferences are never exported to cloud backups or device transfers.
