package lib

import spock.lang.Specification

/**
 * Jobs start each other by full path, and Jenkins only notices a wrong path when
 * the build step runs. Check the paths, and that every job's folder is created.
 */
class JobPathSpec extends Specification {
  // Removed as unused, but infra-monthly still starts it.
  static final Set<String> KNOWN_MISSING = ['infra/build-jenkins-swarm-client']

  static final List<File> JOB_FILES = new File('jobs').listFiles().findAll { it.name.endsWith('.groovy') }

  static Set<String> folders() {
    new File('jobs/util/Common.groovy').text.findAll(/dslFactory\.folder\('([^']+)'\)/) { it[1] } as Set
  }

  static Set<String> jobs() {
    JOB_FILES.collectMany { f ->
      f.text.findAll(/(?s)new Plumber\s*\(\s*name:\s*'([^']+)'/) { it[1] } +
        f.text.findAll(/(?m)^job\('([^']+)'\)/) { it[1] } +
        // the list of clean builds
        f.text.findAll(/(?m)^    name: '([^']+)',/) { it[1] }
    } as Set
  }

  /** Quoted strings in pipelines that look like FOLDER/JOB, as path -> files */
  static Map<String, List<String>> references() {
    def refs = [:].withDefault { [] }
    new File('pipelines').eachFileRecurse { f ->
      if (f.name.endsWith('.groovy')) {
        f.text.findAll(/['"]((?:infra|release|scipipe|sqre)\/[\w\/-]+)['"]/) { it[1] }.each {
          refs[it] << f.path
        }
      }
    }
    refs
  }

  def "every job's folder is created"() {
    expect:
    jobs().findAll { it.contains('/') && !(it[0..<it.lastIndexOf('/')] in folders()) }.isEmpty()
  }

  def "every folder holds a job"() {
    expect:
    folders().findAll { folder -> !jobs().any { it.startsWith("${folder}/") } }.isEmpty()
  }

  def "pipelines only start jobs that exist"() {
    expect:
    references().size() > 10
    references().findAll { path, files -> !(path in jobs()) && !(path in KNOWN_MISSING) }.isEmpty()
  }
}
