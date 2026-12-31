import util.Plumber

def p = new Plumber(name: 'release/nightly-release-cron', dsl: this)
p.pipeline().with {
  description('Periodically trigger the DM pipelines/dax "nightly".')
}
