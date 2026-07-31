package com.mutex.auth.model;

import com.mutex.admin.AdminUser;
import org.bson.Document;
import org.springframework.data.mongodb.core.mapping.event.AbstractMongoEventListener;
import org.springframework.data.mongodb.core.mapping.event.AfterConvertEvent;
import org.springframework.stereotype.Component;

/**
 * Reads the former camel-case verification keys while existing user documents
 * are gradually rewritten with the canonical snake-case fields.
 */
@Component
public class UserVerificationReadCompatibility
        extends AbstractMongoEventListener<Object> {

    @Override
    public void onAfterConvert(AfterConvertEvent<Object> event) {
        Document document = event.getDocument();
        Object user = event.getSource();

        if (user instanceof AdminUser admin) {
            applyLegacyFlags(
                    document,
                    admin::setEmailVerified,
                    admin::setPhoneVerified);
        } else if (user instanceof TenantUser tenantAdmin) {
            applyLegacyFlags(
                    document,
                    tenantAdmin::setEmailVerified,
                    tenantAdmin::setPhoneVerified);
        } else if (user instanceof RecruiterUser recruiter) {
            applyLegacyFlags(
                    document,
                    recruiter::setEmailVerified,
                    recruiter::setPhoneVerified);
        }
    }

    private static void applyLegacyFlags(
            Document document,
            java.util.function.Consumer<Boolean> emailSetter,
            java.util.function.Consumer<Boolean> phoneSetter) {
        if (!document.containsKey("email_verified")
                && Boolean.TRUE.equals(document.getBoolean(
                        "emailVerified"))) {
            emailSetter.accept(true);
        }
        if (!document.containsKey("phone_verified")
                && Boolean.TRUE.equals(document.getBoolean(
                        "phoneVerified"))) {
            phoneSetter.accept(true);
        }
    }
}
