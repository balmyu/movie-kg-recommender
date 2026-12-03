# MovieLens data directory

Extract a MovieLens dataset into this directory. The expected layout is:

```text
data/
  ml-latest-small/
    movies.csv
    ratings.csv
    tags.csv
    links.csv
  imdb/
    title.basics.tsv.gz
    title.crew.tsv.gz
    title.principals.tsv.gz
    name.basics.tsv.gz
```

The CSV files are intentionally ignored by Git. They can be downloaded again
from GroupLens and should not be committed to the repository.

The IMDb files are optional and are streamed directly from gzip archives by the
bulk enrichment importer. Download them from IMDb's non-commercial datasets
page and do not commit or redistribute them.
