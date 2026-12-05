package org.apache.archiva.web.security;

/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */

import org.apache.archiva.redback.rbac.RBACManager;
import org.apache.archiva.redback.rbac.UserAssignment;
import org.apache.archiva.redback.users.User;
import org.apache.archiva.redback.users.UserManager;
import org.apache.archiva.redback.users.UserNotFoundException;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * What the locked-administrator environment check does to a locked account at startup: nothing.
 *
 * <p>
 * The check used to unlock every system administrator it found locked, which quietly undid the
 * brute-force lockout on every restart - an attacker who drove the lock only had to wait for the
 * next deploy. These tests pin the current contract: the check looks, names what it found in the
 * log, and leaves the account (and the violations list) alone. Unlocking is an explicit operator
 * action now.
 *
 * @see <a href="https://github.com/alsutton/archiva/issues/95">issue #95</a>
 */
public class ArchivaLockedAdminEnvironmentCheckTest
{
    private static final String ADMIN = "admin";

    private ArchivaLockedAdminEnvironmentCheck check;

    private final List<String> calls = Collections.synchronizedList( new ArrayList<>() );

    private boolean adminLocked = true;

    private boolean adminKnown = true;

    private List<String> queriedRoles;

    @Before
    public void setUp()
        throws Exception
    {
        check = new ArchivaLockedAdminEnvironmentCheck();

        inject( check, "rbacManager", rbacManager() );
        inject( check, "userManagers", Collections.singletonList( userManager() ) );
    }

    /**
     * The account the check is about: locked, known to the one store, and untouched by the end of the run.
     */
    @Test
    public void aLockedAdministratorIsReportedNotUnlocked()
        throws Exception
    {
        List<String> violations = new ArrayList<>();

        check.validateEnvironment( violations );

        assertTrue( "the check never looked the administrator up", calls.contains( "findUser" ) );
        assertFalse( "the check wrote the user back: " + calls, calls.contains( "updateUser" ) );
        assertFalse( "the check unlocked the account: " + calls, calls.contains( "setLocked" ) );
        assertTrue( "the lock was cleared somewhere", adminLocked );
        assertTrue( "a locked administrator was made a startup violation: " + violations, violations.isEmpty() );
    }

    /**
     * The check asks about system administrators, not about every role in the system.
     */
    @Test
    public void theCheckQueriesTheSystemAdministratorRole()
        throws Exception
    {
        check.validateEnvironment( new ArrayList<>() );

        assertEquals( "the check did not ask for the system administrator role",
                      Collections.singletonList( org.apache.archiva.redback.integration.security.role.RedbackRoleConstants.SYSTEM_ADMINISTRATOR_ROLE ),
                      queriedRoles );
    }

    /**
     * The run-once guard: a second call is a no-op, so a container that runs environment checks per
     * deploy step cannot turn one lookup into several.
     */
    @Test
    public void theCheckRunsOnlyOnce()
        throws Exception
    {
        check.validateEnvironment( new ArrayList<>() );
        int afterFirst = countOf( "findUser" );

        check.validateEnvironment( new ArrayList<>() );

        assertEquals( "the check ran twice", afterFirst, countOf( "findUser" ) );
    }

    /**
     * Not every store knows every principal; one that does not is skipped in silence, and the check
     * carries on rather than failing the startup over a dangling assignment.
     */
    @Test
    public void aStoreThatDoesNotKnowTheAdministratorIsSkipped()
        throws Exception
    {
        adminKnown = false;

        List<String> violations = new ArrayList<>();
        check.validateEnvironment( violations );

        assertTrue( "a missing user became a startup violation: " + violations, violations.isEmpty() );
        assertFalse( "the check wrote to a store that does not know the user", calls.contains( "updateUser" ) );
    }

    // ---------------------------------------------------------------------------------------------
    // the pieces
    // ---------------------------------------------------------------------------------------------

    /** An RBAC manager with exactly one system administrator, and a memory of the roles it was asked about. */
    private RBACManager rbacManager()
    {
        return (RBACManager) Proxy.newProxyInstance( getClass().getClassLoader(),
                                                     new Class<?>[] { RBACManager.class }, ( proxy, method, args ) -> {
            switch ( method.getName() )
            {
                case "getUserAssignmentsForRoles":
                    calls.add( "getUserAssignmentsForRoles" );
                    queriedRoles = new ArrayList<>( (List<String>) args[0] );
                    return Collections.singletonList( assignment( ADMIN ) );
                default:
                    return fallback( method.getName() );
            }
        } );
    }

    /** The one system administrator's assignment. */
    private UserAssignment assignment( String principal )
    {
        return (UserAssignment) Proxy.newProxyInstance( getClass().getClassLoader(),
                                                        new Class<?>[] { UserAssignment.class },
                                                        ( proxy, method, args ) -> {
            if ( "getPrincipal".equals( method.getName() ) )
            {
                return principal;
            }
            return fallback( method.getName() );
        } );
    }

    /** A user store that knows the administrator (or not), and records every write it is offered. */
    private UserManager userManager()
    {
        return (UserManager) Proxy.newProxyInstance( getClass().getClassLoader(),
                                                     new Class<?>[] { UserManager.class }, ( proxy, method, args ) -> {
            switch ( method.getName() )
            {
                case "findUser":
                    calls.add( "findUser" );
                    if ( !adminKnown )
                    {
                        throw new UserNotFoundException( "no such user: " + ADMIN );
                    }
                    return user();
                case "getId":
                    return "test-store";
                case "isReadOnly":
                    return Boolean.FALSE;
                case "updateUser":
                    calls.add( "updateUser" );
                    return args[0];
                default:
                    return fallback( method.getName() );
            }
        } );
    }

    /** The administrator, as the store found it: locked, and watching for anyone trying to change that. */
    private User user()
    {
        return (User) Proxy.newProxyInstance( getClass().getClassLoader(), new Class<?>[] { User.class },
                                              ( proxy, method, args ) -> {
            switch ( method.getName() )
            {
                case "getUsername":
                    return ADMIN;
                case "isLocked":
                    return adminLocked;
                case "setLocked":
                    calls.add( "setLocked" );
                    adminLocked = (Boolean) args[0];
                    return null;
                default:
                    return fallback( method.getName() );
            }
        } );
    }

    // ---------------------------------------------------------------------------------------------
    // plumbing
    // ---------------------------------------------------------------------------------------------

    private int countOf( String call )
    {
        synchronized ( calls )
        {
            return Collections.frequency( calls, call );
        }
    }

    /** The answer a fake gives when the test has not said: {@code false} for booleans, {@code null} for the rest. */
    private static Object fallback( String methodName )
    {
        return methodName.startsWith( "is" ) || methodName.startsWith( "has" ) ? Boolean.FALSE : null;
    }

    static void inject( Object target, String fieldName, Object value )
        throws Exception
    {
        Field field = field( target.getClass(), fieldName );
        field.setAccessible( true );
        field.set( target, value );
    }

    private static Field field( Class<?> type, String fieldName )
    {
        for ( Class<?> c = type; c != null; c = c.getSuperclass() )
        {
            try
            {
                return c.getDeclaredField( fieldName );
            }
            catch ( NoSuchFieldException e )
            {
                // it belongs to a superclass, and the loop will get there
            }
        }
        throw new AssertionError( Arrays.toString( type.getDeclaredFields() ) + " has no field " + fieldName );
    }
}