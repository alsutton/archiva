package org.apache.archiva.rest.services;
/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */

import org.apache.archiva.metadata.model.facets.RepositoryProblemFacet;
import org.apache.archiva.metadata.repository.MetadataRepository;
import org.apache.archiva.metadata.repository.MetadataRepositoryException;
import org.apache.archiva.metadata.repository.RepositorySession;
import org.apache.archiva.metadata.repository.stats.model.RepositoryStatistics;
import org.apache.archiva.metadata.repository.stats.model.RepositoryStatisticsManager;
import org.apache.archiva.rest.api.services.ArchivaRestServiceException;
import org.apache.archiva.rest.api.services.ReportRepositoriesService;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import javax.inject.Inject;
import javax.ws.rs.core.Response;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;

/**
 * DefaultReportRepositoriesService
 *
 * @author Adrien Lecharpentier &lt;adrien.lecharpentier@zenika.com&gt;
 * @since 1.4-M3
 */
@Service( "reportRepositoriesService#rest" )
public class DefaultReportRepositoriesService
    extends AbstractRestService
    implements ReportRepositoriesService
{

    private static final String ALL_REPOSITORIES = "all";

    @Inject
    private RepositoryStatisticsManager repositoryStatisticsManager;

    @Override
    public List<RepositoryStatistics> getStatisticsReport( List<String> repositoriesId, int rowCount, Date startDate,
                                                           Date endDate )
        throws ArchivaRestServiceException
    {
        // statistics exist for every repository in the instance; only the caller's own may be reported
        repositoriesId = restrictedToObservableRepos( repositoriesId );
        switch ( repositoriesId.size() )
        {
            case 0:
                throw new ArchivaRestServiceException( "report.statistics.report.missing-repositories", null );
            case 1:
                return getUniqueRepositoryReport( repositoriesId.get( 0 ), rowCount, startDate, endDate );
            default:
                return getMultipleRepositoriesReport( repositoriesId, rowCount );
        }
    }

    /**
     * Drops the repositories the caller cannot observe from a statistics request. Refuses a request that named at
     * least one repository and none of them is observable, so that "no rights here" cannot be mistaken for
     * "this repository has no statistics".
     */
    private List<String> restrictedToObservableRepos( List<String> repositoriesId )
        throws ArchivaRestServiceException
    {
        if ( repositoriesId == null || repositoriesId.isEmpty() )
        {
            return Collections.emptyList();
        }

        List<String> observableRepos = getObservableRepos();
        List<String> allowed = new ArrayList<>( repositoriesId );
        allowed.retainAll( observableRepos );

        if ( allowed.isEmpty() )
        {
            throw new ArchivaRestServiceException( "report.statistics.report.illegal-access",
                                                   Response.Status.FORBIDDEN.getStatusCode(), null );
        }

        return allowed;
    }

    private List<RepositoryStatistics> getMultipleRepositoriesReport( List<String> repositoriesId, int rowCount )
        throws ArchivaRestServiceException
    {
        RepositorySession repositorySession;
        try
        {
            repositorySession = repositorySessionFactory.createSession();
        }
        catch ( MetadataRepositoryException e )
        {
            // Fail closed: proceeding with a null session below dereferenced it and turned a
            // storage failure into an opaque NPE, and the stack trace went to stdout instead
            // of the log (see #103).
            log.error( "Unable to create a metadata repository session", e );
            throw new ArchivaRestServiceException( "Unable to access the metadata repository", e );
        }
        try
        {
            MetadataRepository metadataRepository = repositorySession.getRepository();
            List<RepositoryStatistics> stats = new ArrayList<>();
            for ( String repo : repositoriesId )
            {
                try
                {
                    stats.add( repositoryStatisticsManager.getLastStatistics( repo ) );
                }
                catch ( MetadataRepositoryException e )
                {
                    log.warn( "Unable to retrieve stats, assuming is empty: {}", e.getMessage(), e );
                }
            }

            return stats.subList( 0, stats.size() > rowCount ? rowCount : stats.size() );
        }
        finally
        {
            repositorySession.close();
        }
    }

    private List<RepositoryStatistics> getUniqueRepositoryReport( String repositoryId, int rowCount, Date startDate,
                                                                  Date endDate )
        throws ArchivaRestServiceException
    {
        RepositorySession repositorySession;
        try
        {
            repositorySession = repositorySessionFactory.createSession();
        }
        catch ( MetadataRepositoryException e )
        {
            // Fail closed: proceeding with a null session below dereferenced it and turned a
            // storage failure into an opaque NPE, and the stack trace went to stdout instead
            // of the log (see #103).
            log.error( "Unable to create a metadata repository session", e );
            throw new ArchivaRestServiceException( "Unable to access the metadata repository", e );
        }
        try
        {
            MetadataRepository metadataRepository = repositorySession.getRepository();
            List<RepositoryStatistics> stats = null;
            try
            {
                stats = repositoryStatisticsManager.getStatisticsInRange( repositoryId, startDate,
                                                                          endDate );
            }
            catch ( MetadataRepositoryException e )
            {
                log.warn( "Unable to retrieve stats, assuming is empty: {}", e.getMessage(), e );
            }
            if ( stats == null || stats.isEmpty() )
            {
                return Collections.<RepositoryStatistics>emptyList();
            }

            return stats.subList( 0, stats.size() > rowCount ? rowCount : stats.size() );
        }
        finally
        {
            repositorySession.close();
        }
    }

    @Override
    public List<RepositoryProblemFacet> getHealthReport( String repository, String groupId, int rowCount )
        throws ArchivaRestServiceException
    {
        RepositorySession repositorySession;
        try
        {
            repositorySession = repositorySessionFactory.createSession();
        }
        catch ( MetadataRepositoryException e )
        {
            // Fail closed: proceeding with a null session below dereferenced it and turned a
            // storage failure into an opaque NPE, and the stack trace went to stdout instead
            // of the log (see #103).
            log.error( "Unable to create a metadata repository session", e );
            throw new ArchivaRestServiceException( "Unable to access the metadata repository", e );
        }
        try
        {
            List<String> observableRepositories = getObservableRepos();
            if ( !ALL_REPOSITORIES.equals( repository ) && !observableRepositories.contains( repository ) )
            {
                throw new ArchivaRestServiceException(
                    "${$.i18n.prop('report.repository.illegal-access', " + repository + ")}", "repositoryId",
                    new IllegalAccessException() );
            }

            if ( !ALL_REPOSITORIES.equals( repository ) )
            {
                observableRepositories = Collections.singletonList( repository );
            }

            List<RepositoryProblemFacet> problemArtifacts = new ArrayList<>();
            MetadataRepository metadataRepository = repositorySession.getRepository();
            for ( String repoId : observableRepositories )
            {
                for ( String name : metadataRepository.getMetadataFacets(repositorySession , repoId, RepositoryProblemFacet.FACET_ID ) )
                {
                    RepositoryProblemFacet metadataFacet =
                        (RepositoryProblemFacet) metadataRepository.getMetadataFacet(repositorySession ,
                            repoId,
                            RepositoryProblemFacet.FACET_ID, name );
                    if ( StringUtils.isEmpty( groupId ) || groupId.equals( metadataFacet.getNamespace() ) )
                    {
                        problemArtifacts.add( metadataFacet );
                    }
                }
            }

            return problemArtifacts;
        }
        catch ( MetadataRepositoryException e )
        {
            throw new ArchivaRestServiceException( e.getMessage(), e );
        }
        finally
        {
            repositorySession.close();
        }
    }
}
