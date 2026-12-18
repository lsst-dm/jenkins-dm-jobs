package lib

import spock.lang.Specification

class InputValidationSpec extends Specification {
  static Object util = PipelineScriptLoader.load('pipelines/lib/util.groovy')
  static Object notify = PipelineScriptLoader.load('pipelines/lib/notify.groovy')

  def "unsafeParams accepts the values the jobs use"() {
    expect:
    notify.unsafeParams([
      REFS: 'tickets/DM-12345 u/someone/test',
      PRODUCTS: 'lsst_distrib\tlsst_sitcom',
      RELEASE_GIT_TAG: 'v888.0.0.rc1',
      DOCKER_IMAGE: 'ghcr.io/lsst/scipipe:al9-w_2026_50@sha256:abc123',
      IMAGE: 'us-central1-docker.pkg.dev/a/b/c,ghcr.io/lsst-sqre/sciplat-lab',
      VERSIONS: 'o_latest, v29_2_1',
      PYTHON_PIN: '',
      NO_PUSH: true,
    ]) == []
    notify.unsafeParams(null) == []
  }

  def "unsafeParams names every parameter with shell syntax"() {
    expect:
    notify.unsafeParams([OK: 'fine', B: 'v1$(id)', A: 'a;b', C: 'a`id`', D: "a\nb"]) == ['A', 'B', 'C', 'D']
  }

  def "imageAllowed accepts only ghcr.io/lsst and ghcr.io/lsst-dm images"() {
    expect:
    util.imageAllowed(image) == allowed

    where:
    image                                     | allowed
    'ghcr.io/lsst/scipipe:d_latest'           | true
    'ghcr.io/lsst/scipipe@sha256:0123abcd'    | true
    'ghcr.io/lsst-dm/docker-scipipe:9-latest' | true
    'ghcr.io/lsst-sqre/sciplat-lab:tag'       | false
    'ghcr.io/lsst-evil/scipipe:tag'           | false
    'docker.io/lsst/scipipe:tag'              | false
    'lsst/scipipe:tag'                        | false
    'evil.io/ghcr.io/lsst/scipipe:tag'        | false
    'ghcr.io/lsst:tag'                        | false
    ''                                        | false
    null                                      | false
  }
}
