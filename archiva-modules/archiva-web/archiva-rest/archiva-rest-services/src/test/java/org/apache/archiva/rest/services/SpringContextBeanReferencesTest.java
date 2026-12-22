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
 *  http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * The REST module's Spring wiring, checked structurally (MRM-110).
 *
 * <p>
 * {@code META-INF/spring-context.xml} in this module stands up both REST servers and references
 * beans by name: ones it defines itself, ones the component scan picks up from {@code @Service}
 * annotations across the Archiva and Redback jars on the classpath, and aliases defined in the
 * {@code META-INF/spring-context.xml} files those same jars ship. The v2 server once referenced a
 * bean - {@code bearerAuthInterceptor#rest} - that existed nowhere, and nothing in the build
 * noticed: the failure only appeared when the v2 server tried to resolve its provider list at
 * runtime, long after the build was green.
 * </p>
 *
 * <p>
 * Booting the full application context in a unit test is not practical here (it drags in CXF and
 * every service), so this test plays the resolver Spring would play: every {@code bean=},
 * {@code ref=} and {@code parent=} name referenced by the context file must be defined either as a
 * bean/alias in one of the {@code META-INF/spring-context.xml} files on the classpath, or as a
 * {@code @Service}/{@code @Component} name in a class file of an Archiva or Redback jar on the
 * test classpath. The class-name discovery is a byte-level constant-pool scan of exactly those
 * jars - the same check that found the dangling reference in the first place, now run in CI.
 * </p>
 */
public class SpringContextBeanReferencesTest
{
    private static final String CONTEXT_RESOURCE = "META-INF/spring-context.xml";

    /**
     * The module context file is recognisable by the v2 server it defines.
     */
    private static final String V2_SERVER_NAME = "v2.archiva";

    @Test
    public void everyBeanReferencedByTheRestSpringContextResolves()
        throws Exception
    {
        List<Document> contextFiles = parseAllContextFiles();
        assertFalse( "no " + CONTEXT_RESOURCE + " found on the test classpath", contextFiles.isEmpty() );

        Set<String> definedNames = new HashSet<>();
        for ( Document context : contextFiles )
        {
            definedNames.addAll( definedBeanNames( context ) );
        }

        Document restContext = restModuleContext( contextFiles );
        assertTrue( "no context file defines the " + V2_SERVER_NAME + " server", restContext != null );

        Set<String> referencedNames = referencedBeanNames( restContext );
        assertFalse( "the context file references no beans at all - is the parser broken?",
                     referencedNames.isEmpty() );

        List<Path> candidates = archivaAndRedbackClasspathEntries();
        assertFalse( "no Archiva/Redback classpath entries to verify component-scanned beans against - "
                         + "the test would pass vacuously", candidates.isEmpty() );

        Set<String> unresolved = new LinkedHashSet<>();
        for ( String name : referencedNames )
        {
            if ( !definedNames.contains( name ) && !foundInClassFiles( candidates, name ) )
            {
                unresolved.add( name );
            }
        }

        assertTrue( "the REST spring context references bean names that resolve nowhere - the servers "
                        + "cannot start with these: " + unresolved, unresolved.isEmpty() );
    }

    // ------------------------------------------------------------------------
    // context file discovery and parsing
    // ------------------------------------------------------------------------

    private static List<Document> parseAllContextFiles()
        throws Exception
    {
        List<Document> documents = new ArrayList<>();
        Enumeration<URL> urls = SpringContextBeanReferencesTest.class.getClassLoader()
            .getResources( CONTEXT_RESOURCE );
        while ( urls.hasMoreElements() )
        {
            URL url = urls.nextElement();
            try ( InputStream in = url.openStream() )
            {
                documents.add( parse( in ) );
            }
            catch ( IOException e )
            {
                // An unreadable context file is not this test's business; skip it.
            }
        }
        return documents;
    }

    private static Document parse( InputStream in )
        throws Exception
    {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware( false );
        return factory.newDocumentBuilder().parse( in );
    }

    /**
     * The module's own context file: the one defining the v2.archiva jaxrs server.
     */
    private static Document restModuleContext( List<Document> contextFiles )
    {
        for ( Document context : contextFiles )
        {
            NodeList servers = context.getElementsByTagName( "jaxrs:server" );
            for ( int i = 0; i < servers.getLength(); i++ )
            {
                if ( V2_SERVER_NAME.equals( ( (Element) servers.item( i ) ).getAttribute( "name" ) ) )
                {
                    return context;
                }
            }
        }
        return null;
    }

    // ------------------------------------------------------------------------
    // bean names: definitions and references
    // ------------------------------------------------------------------------

    private static Set<String> definedBeanNames( Document context )
    {
        Set<String> names = new HashSet<>();
        NodeList beans = context.getElementsByTagName( "bean" );
        for ( int i = 0; i < beans.getLength(); i++ )
        {
            Element bean = (Element) beans.item( i );
            addAllTokens( names, bean.getAttribute( "id" ) );
            addAllTokens( names, bean.getAttribute( "name" ) );
        }
        NodeList aliases = context.getElementsByTagName( "alias" );
        for ( int i = 0; i < aliases.getLength(); i++ )
        {
            Element alias = (Element) aliases.item( i );
            addAllTokens( names, alias.getAttribute( "name" ) );
            addAllTokens( names, alias.getAttribute( "alias" ) );
        }
        return names;
    }

    private static void addAllTokens( Set<String> names, String attribute )
    {
        if ( attribute == null || attribute.isEmpty() )
        {
            return;
        }
        for ( String token : attribute.split( "[,\\s]+" ) )
        {
            if ( !token.isEmpty() )
            {
                names.add( token );
            }
        }
    }

    /**
     * Every bean name the context file points at: {@code bean=} attributes ({@code <ref>}
     * elements), {@code ref=} attributes ({@code <property>} elements) and {@code parent=}
     * attributes on bean definitions.
     */
    private static Set<String> referencedBeanNames( Document context )
    {
        Set<String> names = new LinkedHashSet<>();
        collectReferences( context.getDocumentElement(), names );
        return names;
    }

    private static void collectReferences( Node node, Set<String> names )
    {
        if ( node instanceof Element )
        {
            Element element = (Element) node;
            addIfPresent( names, element.getAttribute( "bean" ) );
            addIfPresent( names, element.getAttribute( "ref" ) );
            if ( "bean".equals( element.getTagName() ) )
            {
                addIfPresent( names, element.getAttribute( "parent" ) );
            }
        }
        NodeList children = node.getChildNodes();
        for ( int i = 0; i < children.getLength(); i++ )
        {
            collectReferences( children.item( i ), names );
        }
    }

    private static void addIfPresent( Set<String> names, String attribute )
    {
        if ( attribute != null && !attribute.isEmpty() )
        {
            names.add( attribute );
        }
    }

    // ------------------------------------------------------------------------
    // classpath: candidate jars and directories
    // ------------------------------------------------------------------------

    /**
     * The test classpath, with manifest pathing jars expanded, narrowed to the Archiva and Redback
     * entries whose {@code @Service} names the component scan could contribute.
     */
    private static List<Path> archivaAndRedbackClasspathEntries()
        throws IOException
    {
        List<Path> entries = new ArrayList<>();
        Set<Path> seen = new HashSet<>();
        collectClasspathEntries( System.getProperty( "java.class.path" ), entries, seen );

        List<Path> candidates = new ArrayList<>();
        for ( Path entry : entries )
        {
            String name = entry.getFileName().toString().toLowerCase();
            if ( name.contains( "archiva" ) || name.contains( "redback" ) )
            {
                candidates.add( entry );
            }
        }
        return candidates;
    }

    private static void collectClasspathEntries( String classpath, List<Path> entries, Set<Path> seen )
        throws IOException
    {
        if ( classpath == null || classpath.isEmpty() )
        {
            return;
        }
        for ( String entry : classpath.split( File.pathSeparator ) )
        {
            if ( entry.isEmpty() )
            {
                continue;
            }
            Path path = Paths.get( entry );
            if ( !seen.add( path ) )
            {
                continue;
            }
            if ( Files.isDirectory( path ) )
            {
                entries.add( path );
                continue;
            }
            if ( !path.toString().endsWith( ".jar" ) || !Files.isRegularFile( path ) )
            {
                continue;
            }
            List<String> inner = manifestClassPathEntries( path );
            if ( inner != null )
            {
                // A pathing jar: its Class-Path entries are resolved against the jar's own location.
                collectClasspathEntries( String.join( File.pathSeparator,
                                                      relativise( inner, path.getParent() ) ), entries, seen );
            }
            else
            {
                entries.add( path );
            }
        }
    }

    private static List<String> manifestClassPathEntries( Path jar )
        throws IOException
    {
        try ( JarFile jarFile = new JarFile( jar.toFile() ) )
        {
            Manifest manifest = jarFile.getManifest();
            if ( manifest == null )
            {
                return null;
            }
            String classPath = manifest.getMainAttributes().getValue( Attributes.Name.CLASS_PATH );
            if ( classPath == null || classPath.isEmpty() )
            {
                return null;
            }
            List<String> entries = new ArrayList<>();
            for ( String entry : classPath.split( " +" ) )
            {
                if ( !entry.isEmpty() )
                {
                    entries.add( entry );
                }
            }
            return entries.isEmpty() ? null : entries;
        }
    }

    private static List<String> relativise( List<String> entries, Path base )
    {
        List<String> resolved = new ArrayList<>( entries.size() );
        for ( String entry : entries )
        {
            Path path = Paths.get( entry );
            resolved.add( ( base != null && !path.isAbsolute() ? base.resolve( path ).normalize() : path ).toString() );
        }
        return resolved;
    }

    // ------------------------------------------------------------------------
    // constant-pool scan for @Service names
    // ------------------------------------------------------------------------

    /**
     * True when the byte sequence of {@code beanName} occurs in any class file of any candidate
     * entry - the constant-pool scan that a {@code @Service("beanName")} annotation value leaves
     * behind, and the same technique that exposed the dangling {@code bearerAuthInterceptor#rest}
     * reference.
     */
    private static boolean foundInClassFiles( List<Path> candidates, String beanName )
        throws IOException
    {
        byte[] needle = beanName.getBytes( StandardCharsets.UTF_8 );
        for ( Path candidate : candidates )
        {
            if ( Files.isDirectory( candidate ) )
            {
                if ( classFilesInDirectory( candidate, needle ) )
                {
                    return true;
                }
            }
            else if ( classFilesInJar( candidate, needle ) )
            {
                return true;
            }
        }
        return false;
    }

    private static boolean classFilesInJar( Path jar, byte[] needle )
        throws IOException
    {
        try ( JarFile jarFile = new JarFile( jar.toFile() ) )
        {
            Enumeration<JarEntry> entries = jarFile.entries();
            while ( entries.hasMoreElements() )
            {
                JarEntry entry = entries.nextElement();
                if ( !entry.getName().endsWith( ".class" ) )
                {
                    continue;
                }
                try ( InputStream in = jarFile.getInputStream( entry ) )
                {
                    if ( contains( in, needle ) )
                    {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean classFilesInDirectory( Path directory, byte[] needle )
        throws IOException
    {
        try ( Stream<Path> paths = Files.walk( directory ) )
        {
            List<Path> classFiles = paths.filter( Files::isRegularFile )
                .filter( p -> p.toString().endsWith( ".class" ) ).collect( Collectors.toList() );
            for ( Path classFile : classFiles )
            {
                try ( InputStream in = Files.newInputStream( classFile ) )
                {
                    if ( contains( in, needle ) )
                    {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean contains( InputStream in, byte[] needle )
        throws IOException
    {
        byte[] buffer = readAll( in );
        outer:
        for ( int i = 0; i <= buffer.length - needle.length; i++ )
        {
            for ( int j = 0; j < needle.length; j++ )
            {
                if ( buffer[ i + j ] != needle[ j ] )
                {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    private static byte[] readAll( InputStream in )
        throws IOException
    {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] chunk = new byte[ 8192 ];
        int read;
        while ( ( read = in.read( chunk ) ) != -1 )
        {
            out.write( chunk, 0, read );
        }
        return out.toByteArray();
    }
}