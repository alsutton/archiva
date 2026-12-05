package org.apache.archiva.common.utils;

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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Registry of striped locks used to serialize promotions of files onto shared filesystem
 * paths, replacing the {@code synchronized (path.intern())} pattern.
 *
 * <p>Interning a path string has two problems on a repository server: every interned string
 * is kept alive for the lifetime of the JVM (unbounded memory growth, one entry per distinct
 * artifact path ever promoted), and the raw path string is not a canonical key — {@code a/./b}
 * and {@code a/b}, or a path reached through a symlink and one that bypasses it, would get
 * different monitors and the serialization would silently not happen.
 *
 * <p>This registry uses a fixed number of stripes, so memory is bounded no matter how many
 * distinct paths are promoted. Two different paths may occasionally share a stripe; that only
 * adds harmless serialization. Keys are canonicalized by resolving symlinks in the deepest
 * existing ancestor of the target, so paths pointing at the same file map to the same lock
 * even when the target itself does not exist yet.
 *
 * <p>Note that these locks are JVM-local. Promotions racing across instances that share a
 * storage volume still need distributed coordination; the registry only fixes the
 * single-instance case correctly.
 */
public final class PathLockRegistry {

    /** Number of stripes. Must be a power of two. */
    private static final int STRIPES = 128;

    private static final ReentrantLock[] LOCKS = new ReentrantLock[STRIPES];

    static {
        for ( int i = 0; i < STRIPES; i++ ) {
            LOCKS[ i ] = new ReentrantLock();
        }
    }

    private PathLockRegistry() {
        // utility
    }

    /**
     * Returns the lock guarding the given target path. The key is the canonical form of the
     * path: absolute, normalized, with symlinks in existing ancestors resolved.
     *
     * @param path the target path; need not exist
     * @return the lock serializing operations on that path within this JVM
     */
    public static ReentrantLock lockFor( Path path ) {
        return lockForKey( canonicalKey( path ) );
    }

    /**
     * Returns the lock guarding the given path key. Unlike {@link #lockFor(Path)} this only
     * normalizes lexically; it is the fallback for callers that have no file path.
     *
     * @param pathKey a raw path string
     * @return the lock serializing operations on that path within this JVM
     */
    public static ReentrantLock lockForKey( String pathKey ) {
        Path abs = Paths.get( pathKey ).toAbsolutePath().normalize();
        return LOCKS[ Math.floorMod( abs.toString().hashCode(), STRIPES ) ];
    }

    /**
     * Canonicalizes {@code path}: absolute and normalized, then — walking up to the deepest
     * existing ancestor — symlink-resolved, with the not-yet-existing tail re-appended. If
     * nothing can be resolved (no existing ancestor, or an I/O failure), falls back to the
     * lexical absolute form.
     */
    private static String canonicalKey( Path path ) {
        Path abs = path.toAbsolutePath().normalize();
        Deque<String> missing = new ArrayDeque<>();
        Path current = abs;
        while ( current != null && !Files.exists( current ) ) {
            missing.addFirst( current.getFileName().toString() );
            current = current.getParent();
        }
        if ( current != null ) {
            try {
                Path real = current.toRealPath();
                for ( String name : missing ) {
                    real = real.resolve( name );
                }
                return real.toString();
            } catch ( IOException ignored ) {
                // fall through to the lexical key
            }
        }
        return abs.toString();
    }
}