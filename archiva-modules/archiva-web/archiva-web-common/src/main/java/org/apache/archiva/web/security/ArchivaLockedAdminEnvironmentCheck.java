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

import org.apache.archiva.admin.model.RepositoryAdminException;
import org.apache.archiva.admin.model.runtime.RedbackRuntimeConfigurationAdmin;
import org.apache.archiva.redback.integration.security.role.RedbackRoleConstants;
import org.apache.archiva.redback.rbac.RBACManager;
import org.apache.archiva.redback.rbac.RbacManagerException;
import org.apache.archiva.redback.rbac.UserAssignment;
import org.apache.archiva.redback.system.check.EnvironmentCheck;
import org.apache.archiva.redback.users.User;
import org.apache.archiva.redback.users.UserManager;
import org.apache.archiva.redback.users.UserManagerException;
import org.apache.archiva.redback.users.UserNotFoundException;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Service;

import javax.annotation.PostConstruct;
import javax.inject.Inject;
import javax.inject.Named;
import java.util.ArrayList;
import java.util.List;

/**
 * @author Olivier Lamy
 */
@Service( "environmentCheck#archiva-locked-admin-check" )
public class ArchivaLockedAdminEnvironmentCheck
    implements EnvironmentCheck
{

    protected Logger log = LoggerFactory.getLogger( getClass() );


    @Inject
    @Named( value = "rbacManager#cached" )
    private RBACManager rbacManager;

    /**
     * boolean detailing if this environment check has been executed
     */
    private boolean checked = false;

    @Inject
    private ApplicationContext applicationContext;

    @Inject
    private RedbackRuntimeConfigurationAdmin redbackRuntimeConfigurationAdmin;

    private List<UserManager> userManagers;

    @PostConstruct
    protected void initialize()
        throws RepositoryAdminException
    {
        List<String> userManagerImpls =
            redbackRuntimeConfigurationAdmin.getRedbackRuntimeConfiguration().getUserManagerImpls();

        List<String> updated = new ArrayList<>(  );
        userManagers = new ArrayList<>( userManagerImpls.size() );

        for ( String beanId : userManagerImpls )
        {
            // for migration purpose to help users
            if ( StringUtils.equalsIgnoreCase( beanId, "jdo" ))
            {
                log.info( "jdo is not anymore supported we auto update to jpa" );
                beanId = "jpa";
            }
            updated.add( beanId );
            userManagers.add( applicationContext.getBean( "userManager#" + beanId, UserManager.class ) );
        }
        redbackRuntimeConfigurationAdmin.getRedbackRuntimeConfiguration().setUserManagerImpls( updated );
    }

    /**
     * Reports system administrator accounts that are locked, and leaves them locked.
     *
     * <p>
     * This check used to unlock every locked administrator at startup. That quietly undid the brute-force
     * lockout on every restart: an attacker who drove the lock only had to wait for the next deploy, and the
     * only trace was a single info line. The lock now survives restarts, and unlocking is the explicit
     * operator action it always should have been - user management UI, or the redback
     * {@code userService/unlockUser} endpoint. This check exists so the locked accounts are named loudly in
     * the log at startup instead.
     *
     * <p>
     * The violations list is deliberately left untouched: a locked administrator is a state to report, not a
     * condition that should keep the whole server from starting.
     *
     * @param violations unused, see above
     */
    @Override
    public void validateEnvironment( List<String> violations )
    {
        if ( checked )
        {
            return;
        }
        checked = true;

        List<String> roles = new ArrayList<>();
        roles.add( RedbackRoleConstants.SYSTEM_ADMINISTRATOR_ROLE );

        List<? extends UserAssignment> systemAdministrators;
        try
        {
            systemAdministrators = rbacManager.getUserAssignmentsForRoles( roles );
        }
        catch ( RbacManagerException e )
        {
            log.warn( "Exception when checking for locked admin users: {}", e.getMessage(), e );
            return;
        }

        for ( UserAssignment userAssignment : systemAdministrators )
        {
            String principal = userAssignment.getPrincipal();

            for ( UserManager userManager : userManagers )
            {
                try
                {
                    User admin = userManager.findUser( principal );

                    if ( admin.isLocked() )
                    {
                        // Name the account and the way out; do not touch it (see #95).
                        log.warn( "System administrator '{}' is locked: logins will be refused until an "
                                + "administrator unlocks the account explicitly (user management UI, or the "
                                + "redback userService unlock endpoint). Archiva does not unlock accounts at "
                                + "startup.", admin.getUsername() );
                    }
                }
                catch ( UserNotFoundException ne )
                {
                    // Not every store knows every principal; the other managers get their turn below.
                    log.debug( "User '{}' not found in user manager {}", principal, userManager.getId() );
                }
                catch ( UserManagerException e )
                {
                    log.warn( "fail to find user {} for admin lock check: {}", principal, e.getMessage() );
                }
            }
        }
    }
}
