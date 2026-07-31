package com.mutex.auth.model;

import com.mutex.admin.AdminUser;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.event.AfterConvertEvent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class UserVerificationMetadataTest {

    @Test
    void everyUserCollectionUsesTheSameVerificationFieldNames() {
        assertVerificationFields(AdminUser.class);
        assertVerificationFields(TenantUser.class);
        assertVerificationFields(RecruiterUser.class);
    }

    @Test
    void unverifiedIsTheSafeDefaultForEveryUserCollection() {
        AdminUser admin = AdminUser.builder().build();
        TenantUser tenantAdmin = TenantUser.builder().build();
        RecruiterUser recruiter = RecruiterUser.builder().build();

        assertFalse(admin.isEmailVerified());
        assertFalse(admin.isPhoneVerified());
        assertFalse(tenantAdmin.isEmailVerified());
        assertFalse(tenantAdmin.isPhoneVerified());
        assertFalse(recruiter.isEmailVerified());
        assertFalse(recruiter.isPhoneVerified());
    }

    @Test
    void legacyCamelCaseEmailVerificationRemainsReadable() {
        TenantUser tenantAdmin = TenantUser.builder().build();
        Document legacyDocument = new Document(
                "emailVerified",
                true);

        new UserVerificationReadCompatibility().onAfterConvert(
                new AfterConvertEvent<>(
                        legacyDocument,
                        tenantAdmin,
                        "tenant_users"));

        assertEquals(true, tenantAdmin.isEmailVerified());
        assertFalse(tenantAdmin.isPhoneVerified());
    }

    private static void assertVerificationFields(Class<?> userType) {
        assertMongoField(userType, "emailVerified", "email_verified");
        assertMongoField(userType, "phoneVerified", "phone_verified");
    }

    private static void assertMongoField(
            Class<?> userType,
            String javaField,
            String mongoField) {
        try {
            Field mapping = userType
                    .getDeclaredField(javaField)
                    .getAnnotation(Field.class);
            assertNotNull(mapping, userType.getSimpleName() + "." + javaField);
            assertEquals(mongoField, mapping.value());
        } catch (NoSuchFieldException error) {
            throw new AssertionError(
                    userType.getSimpleName() + " is missing " + javaField,
                    error);
        }
    }
}
