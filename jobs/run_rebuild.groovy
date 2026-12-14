import util.Plumber
import org.yaml.snakeyaml.Yaml

def scipipe = new Yaml().load(readFileFromWorkspace('etc/scipipe/build_matrix.yaml'))

def p = new Plumber(name: 'release/run-rebuild', dsl: this)
p.pipeline().with {
  description('run rebuild in the canonical LSST DM build environment.  Only us this job when preparing to publish EUPS distrib packages.')

  parameters {
    stringParam('REFS', null, 'Whitespace delimited list of "refs" to attempt to build.  Priority is highest -> lowest from left to right.  "main" is implicitly appended to the right side of the list, if not specified.')
    stringParam('PRODUCTS', null, 'Whitespace delimited list of EUPS products to build.')
    booleanParam('BUILD_DOCS', false, 'Build and publish documentation.')
    booleanParam('NO_BINARY_FETCH', true, 'pass -B flag to rebuild -- builds all binary')
    booleanParam('PREP_ONLY', false, 'Pass -p flag to lsstsw/bin/rebuild -- prepare git clones/a manifest but do not build products.')
    booleanParam('GLIBC_FLAG', false, 'Pass a flag to force conda solver to target glibc 2.17. So the rebuild resolves for RHE7-era host such as USDF cvmfs')
    stringParam('TIMEOUT', '8', 'build timeout in hours')
    stringParam('SPLENV_REF', scipipe.template.splenv_ref, 'conda env ref')
    choiceParam('PYTHON_PIN', [''] + scipipe.template.experimental_python, 'Build the conda env with a specific python version. Empty uses the rubin-env default')
    booleanParam('PUBLISH', false, 'Publish EUPS distrib packages from the stack built in this job (runs in the same pod as the build).')
    stringParam('EUPS_TAG', null, 'Whitespace delimited EUPS distrib tag(s) to publish, e.g. "d.2026.06.27 d_latest". Only used when PUBLISH=true.')
    choiceParam('EUPSPKG_SOURCE', ['git', 'package'], 'type of "eupspkg" to create -- "git" should always be used except for a final (non-rc) release. Only used when PUBLISH=true.')
    stringParam('RUBINENV_VER', scipipe.template.splenv_ref, 'conda env ref used for the publish env')
    stringParam('SAVE_CACHE_TAG', '', 'Upload the built lsstsw tree to the lsstsw cache bucket under this tag. Empty (default) disables the upload. Use a per-build temporary tag (eg. the dated eups tag) -- the release pipeline promotes it to d_latest only once the rest of the release succeeds, so never pass d_latest directly.')
    booleanParam('NO_VERSIONDB_PUSH', false, 'Skip push to remote versiondb repo.')
  }
}
