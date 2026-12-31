import util.Plumber

def p = new Plumber(name: 'infra/infra-daily', dsl: this)
p.pipeline().with {
  description('Periodic builds of infra jobs.')
}
