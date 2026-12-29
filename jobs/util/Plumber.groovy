package util

import javaposse.jobdsl.dsl.DslFactory
import javaposse.jobdsl.dsl.Job
import util.Common

class Plumber {
  String name
  String script
  DslFactory dsl

  def script() {
    if (!script) {
      return "pipelines/${name.tr('-', '_')}.groovy"
    }
    script
  }

  Job pipeline() {
    Common.makeFolders(dsl)

    // Read these outside the closure: inside it `dsl` resolves against the job
    // being built, which the Job DSL sandbox rejects.
    def repo = dsl.SEED_JOB.scm.userRemoteConfigs.get(0).getUrl()
    def ref  = dsl.SEED_JOB.scm.getBranches().get(0).getName()
    def path = script()

    dsl.pipelineJob(name) {
      keepDependencies()
      // properties {
      //   disableConcurrentBuilds()
      // }

      logRotator {
        artifactDaysToKeep(180)
        daysToKeep(365)
      }

      definition {
        cpsScm {
          scm {
            git {
              remote {
                url(repo)
              }
              branch(ref)
              extensions {
                pathRestriction {
                  includedRegions(path)
                  excludedRegions(null)
                }
              }
            }
          }
          scriptPath(path)
        }
      } // definition
    } // pipelineJob
  } // pipeline
} // class
