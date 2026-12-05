package org.apache.archiva.rest.v2.interceptor;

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
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */

import org.apache.archiva.rest.api.v2.svc.ArchivaRestError;
import org.apache.archiva.rest.api.v2.svc.ArchivaRestServiceException;
import org.junit.Test;

import javax.ws.rs.core.Response;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;

/**
 * v2 twin of the v1 mapper test: the reason phrase no longer carries the raw exception message
 * (see #103), the status code is kept, and every failure carries the server-log correlation id.
 */
public class ArchivaRestServiceExceptionMapperTest
{
    private final ArchivaRestServiceExceptionMapper mapper = new ArchivaRestServiceExceptionMapper();

    @Test
    public void serverErrorKeepsStatusCodeButNotTheMessageOnTheStatusLine()
        throws Exception
    {
        String internal = "org.apache.jackrabbit Oak QueryParseException near 'select //x'";
        ArchivaRestServiceException e = new ArchivaRestServiceException( internal, 500 );

        Response response = mapper.toResponse( e );

        assertEquals( 500, response.getStatus() );
        assertNotEquals( internal, response.getStatusInfo().getReasonPhrase() );
        assertNotNull( "every failure must carry the server-log correlation id",
                         response.getHeaderString( ArchivaRestServiceExceptionMapper.ERROR_ID_HEADER ) );
        // the body still carries the detail: that is where clients read it
        ArchivaRestError body = (ArchivaRestError) response.getEntity();
        assertFalse( body.getErrorMessages().isEmpty() );
    }

    @Test
    public void defaultStatusCodeIsPreserved()
        throws Exception
    {
        // the no-code constructor defaults to 500
        ArchivaRestServiceException e = new ArchivaRestServiceException( "something failed" );

        Response response = mapper.toResponse( e );

        assertEquals( 500, response.getStatus() );
        assertNotNull( response.getHeaderString( ArchivaRestServiceExceptionMapper.ERROR_ID_HEADER ) );
    }
}