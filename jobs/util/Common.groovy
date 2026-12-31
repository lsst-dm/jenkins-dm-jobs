package util

import javaposse.jobdsl.dsl.DslFactory
import javaposse.jobdsl.dsl.Folder
import javaposse.jobdsl.dsl.Job

class Common {
  static void addNotification(Job job) {
    job.with {
      publishers {
        /*
        slackNotifier {
          room(null)
          notifyAborted(true)
          notifyFailure(true)
          notifyNotBuilt(true)
          notifyUnstable(false)
          notifyBackToNormal(false)
          notifySuccess(true)
          notifyRepeatedFailure(false)
          startNotification(true)
          includeTestSummary(false)
          includeCustomMessage(true)
          customMessage('(<${RUN_DISPLAY_URL}/console|Console>)')
          sendAs(null)
          commitInfoChoice('NONE')
          teamDomain(null)
          authToken(null)
        }
        */
      }
    }
  }

  static void makeFolders(DslFactory dslFactory) {
    dslFactory.folder('infra') {
      description('Infrastructure jobs')
    }

    dslFactory.folder('release') {
      description('Jobs related to software release management.')
    }

    dslFactory.folder('scipipe') {
      description('Science Pipelines / witchcraft.')
    }
  }
}
