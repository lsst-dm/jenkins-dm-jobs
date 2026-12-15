import util.Plumber
import org.yaml.snakeyaml.Yaml

def scipipe = new Yaml().load(readFileFromWorkspace('etc/scipipe/build_matrix.yaml'))

def p = new Plumber(name: 'release/tarball', dsl: this)
p.pipeline().with {
  description('build and publish EUPS distrib "tarball" packages')

  parameters {
    // XXX This is a kludge around lsst_ci requiring git-lfs backed products
    // stringParam('PRODUCTS', scipipe.canonical.products,
    //  'Whitespace delimited list of EUPS products to build.')
    stringParam('PRODUCTS', scipipe.tarball.products,
      'Whitespace delimited list of EUPS products to build.')
    stringParam('EUPS_TAG', null, 'published EUPS tag')
    booleanParam('SMOKE', false, 'Run a post-build installation test of generated EUPS distrib traballs.')
    booleanParam('RUN_SCONS_CHECK', false, '(no-op without SMOKE) Manually checkout the "base" product and invoke "scons".')
    booleanParam('PUBLISH', false, 'Publish generated EUPS distrib tarballs.')
    booleanParam('WIPEOUT', false, 'Completely wipe out workspace(s) before starting build.')
    stringParam('TIMEOUT', '23', 'build timeout in hours')
    stringParam('IMAGE', null, 'Pipeline base docker image (e.g. docker.io/lsstdm/scipipe-base:8 or empty for macOS)')
    choiceParam('LABEL', ['linux-64', 'linux-aarch64', 'osx-64', 'osx-arm64'], 'Jenkins build agent label')
    stringParam('COMPILER', 'conda-system', 'compiler version string')
    choiceParam('PYTHON_VERSION', ['3'], 'Python major version')
    choiceParam('PYTHON_PIN', [''] + scipipe.template.experimental_python, 'EXPERIMENTAL.  Build with a specific python version, eg. "3.14".  Empty (the default) uses the python rubin-env selects.  A pinned build publishes under a "-py<version>" suffixed path, eg. miniconda3-py38_4.9.2-14.1.0-py314.')
    stringParam('MINIVER', scipipe.template.tarball_defaults.miniver, 'Miniconda installer version')
    stringParam('SPLENV_REF', scipipe.template.splenv_ref, 'LSST conda package set ref')
    stringParam('RUBINENV_VER', scipipe.template.splenv_ref, 'rubin-env version')
    choiceParam('OSFAMILY', ['redhat', 'osx'], 'Published osfamily name')
    stringParam('PLATFORM', null, 'Published platform name (el7, 10.9)')
  }
}
