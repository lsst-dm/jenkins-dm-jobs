import util.Plumber
import org.yaml.snakeyaml.Yaml

def scipipe = new Yaml().load(readFileFromWorkspace('etc/scipipe/build_matrix.yaml'))

def p = new Plumber(name: 'sqre/infra/build_docker_newinstall', dsl: this)
p.pipeline().with {
  description('Constructs docker docker-newinstall images.')

  parameters {
    booleanParam('NO_PUSH', false, 'Do not push image to docker registry.')
    stringParam('SPLENV_REF', scipipe.template.splenv_ref, 'conda env ref')
    choiceParam('PYTHON_PIN', [''] + scipipe.template.experimental_python, 'EXPERIMENTAL.  Create the conda env with a specific python version, eg. "3.14".  A pinned image is pushed only as <tag>-<SPLENV_REF>-py<version>, eg. 9-latest-14.1.0-py314, and never moves 9-latest or latest.  Empty (the default) uses the python rubin-env selects.')
  }
}
