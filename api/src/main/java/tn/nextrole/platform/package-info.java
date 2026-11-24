/**
 * The shared kernel: security (session cookie, CSRF, roles), row-level security on every connection,
 * errors, rate limits, encryption, file storage and the audit log. Every module may use it.
 */
@ApplicationModule(type = ApplicationModule.Type.OPEN, displayName = "Platform")
package tn.nextrole.platform;

import org.springframework.modulith.ApplicationModule;
