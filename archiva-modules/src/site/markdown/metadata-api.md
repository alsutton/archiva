# Metadata API

## Metadata API and Persistence

The Metadata Java API is comprised of the following:

- The Java model

- The Metadata repository API

- The plugins for storing the metadata repository content

## Metadata Models

The Java model is a very simply representation of the metadata. Presently the following are represented:

- [repository metadata facets](./apidocs/reference/org/apache/archiva/metadata/model/MetadataFacet.html)

- [project metadata](./apidocs/reference/org/apache/archiva/metadata/model/ProjectMetadata.html)

- [project version metadata](./apidocs/reference/org/apache/archiva/metadata/model/ProjectVersionMetadata.html)

- various subtypes

More information can be found in the
[org.apache.archiva.metadata.model](./apidocs/reference/org/apache/archiva/metadata/model/package-summary.html) package,
or the [metadata-model](./metadata/metadata-model/index.html) module.

## Metadata Repository API

The metadata repository API is responsible for accessing the metadata repository and persisting changes. This is
handled by the [MetadataRepository](./apidocs/reference/org/apache/archiva/metadata/repository/MetadataRepository.html)
class.

More information can be found in the [metadata-repository-api](./metadata/metadata-repository-api/index.html)
module.

## Persistence

Currently, the only implementation of persistence for the metadata content is a flat-file option using Java
properties. The code is note yet production quality. You can find out more in the:
[FileMetadataRepository](./apidocs/reference/org/apache/archiva/metadata/repository/file/FileMetadataRepository.html)
class.
