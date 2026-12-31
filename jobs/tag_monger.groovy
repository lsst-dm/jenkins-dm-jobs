import util.Plumber

def p = new Plumber(name: 'infra/tag-monger', dsl: this)
p.pipeline()
