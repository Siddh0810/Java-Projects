package com.familywealth.auth.entity;

/** ADMIN manages one household; PLATFORM_ADMIN runs the installation and sees no household's finances. */
public enum Role { ADMIN, FAMILY_MEMBER, READ_ONLY, PLATFORM_ADMIN }
